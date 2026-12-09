-- =====================================================================
-- REALITY VAULT · WATCH PARTY (ver con amigos, sincronizado)
-- Pegá TODO este archivo en Supabase → SQL Editor → New query → Run.
-- Se puede correr más de una vez sin romper nada.
--
-- Cómo funciona:
--  · Las tablas tienen RLS: nadie puede escribir directo. Todo cambio pasa por
--    funciones (security definer) que validan quién sos y qué podés hacer.
--  · La sala guarda el estado OFICIAL de la reproducción: posición (pos) medida
--    en un instante del servidor (at), si está en pausa y un número de versión
--    (rev). Cada navegador calcula dónde debería estar con el reloj del servidor.
--  · Los cambios llegan a todos por Supabase Realtime (postgres_changes).
-- =====================================================================

-- 1. Tablas -----------------------------------------------------------
create table if not exists public.wp_rooms (
  id            uuid primary key default gen_random_uuid(),
  code          text not null unique,                       -- 8 caracteres (ABCD2345), difícil de adivinar
  host_id       uuid not null references auth.users(id) on delete cascade,
  title_id      text not null,
  season        int,
  episode       int,
  -- estado oficial de la reproducción
  paused        boolean not null default true,
  pos           double precision not null default 0,       -- segundos, medidos en "at"
  at            timestamptz not null default now(),
  rev           bigint not null default 0,
  started       boolean not null default false,
  -- configuración
  privacy       text not null default 'link' check (privacy in ('link','private')),  -- private: el anfitrión aprueba a cada uno
  locked        boolean not null default false,             -- cerrada: no entra nadie más
  guest_control boolean not null default false,
  chat_on       boolean not null default true,
  late_join     boolean not null default true,
  max_people    int not null default 8 check (max_people between 2 and 20),
  status        text not null default 'open' check (status in ('open','ended')),
  created_at    timestamptz not null default now(),
  last_active   timestamptz not null default now(),
  ended_at      timestamptz
);
create index if not exists wp_rooms_status_idx on public.wp_rooms (status, last_active);

create table if not exists public.wp_members (
  room_id    uuid not null references public.wp_rooms(id) on delete cascade,
  user_id    uuid not null references auth.users(id) on delete cascade,
  name       text not null,
  avatar     text,
  state      text not null default 'in' check (state in ('pending','in','left','kicked')),
  muted      boolean not null default false,
  joined_at  timestamptz not null default now(),
  last_seen  timestamptz not null default now(),
  -- límite de acciones (anti-spam): ventana de 10 s
  rl_at      timestamptz not null default now(),
  rl_ctl     int not null default 0,
  rl_msg     int not null default 0,
  primary key (room_id, user_id)
);
create index if not exists wp_members_user_idx on public.wp_members (user_id);

create table if not exists public.wp_messages (
  id         bigint generated always as identity primary key,
  room_id    uuid not null references public.wp_rooms(id) on delete cascade,
  user_id    uuid,
  name       text,
  avatar     text,
  kind       text not null default 'user' check (kind in ('user','system')),
  body       text not null check (char_length(body) between 1 and 500),
  created_at timestamptz not null default now()
);
create index if not exists wp_messages_room_idx on public.wp_messages (room_id, id);

-- intentos de búsqueda de salas por código (para frenar a quien prueba códigos al azar)
create table if not exists public.wp_attempts (
  user_id uuid not null,
  at      timestamptz not null default now()
);
create index if not exists wp_attempts_idx on public.wp_attempts (user_id, at);

-- 2. Seguridad (RLS) ----------------------------------------------------
alter table public.wp_rooms    enable row level security;
alter table public.wp_members  enable row level security;
alter table public.wp_messages enable row level security;
alter table public.wp_attempts enable row level security;   -- sin políticas: nadie la lee desde afuera

create or replace function public.wp_is_member(r uuid)
returns boolean language sql stable security definer set search_path = public as $$
  select exists (select 1 from public.wp_members m
                 where m.room_id = r and m.user_id = auth.uid() and m.state in ('in','left'));
$$;

drop policy if exists wp_rooms_read on public.wp_rooms;
create policy wp_rooms_read on public.wp_rooms for select to authenticated using (public.wp_is_member(id));

drop policy if exists wp_members_read on public.wp_members;
create policy wp_members_read on public.wp_members for select to authenticated
  using (user_id = auth.uid() or public.wp_is_member(room_id));   -- cada uno ve su propia fila (así se entera si lo expulsaron)

drop policy if exists wp_messages_read on public.wp_messages;
create policy wp_messages_read on public.wp_messages for select to authenticated using (public.wp_is_member(room_id));
-- Sin políticas de insert/update/delete: solo las funciones de abajo escriben.

-- 3. Ayudantes -----------------------------------------------------------
create or replace function public.wp_now()
returns double precision language sql volatile as $$ select extract(epoch from clock_timestamp()) * 1000 $$;

create or replace function public.wp_clean_name(n text) returns text language sql immutable as $$
  select left(regexp_replace(coalesce(nullif(btrim(n), ''), 'Invitado'), '[\u0000-\u001f<>]', '', 'g'), 40)
$$;
create or replace function public.wp_clean_avatar(a text) returns text language sql immutable as $$
  select case when a ~ '^/avatars/[A-Za-z0-9_-]+\.(png|jpg|jpeg|webp)$' then a
              when a ~ '^https://[A-Za-z0-9.-]+/[A-Za-z0-9_./%-]+\.(png|jpg|jpeg|webp)$' and char_length(a) < 300 then a
              else null end
$$;

create or replace function public.wp_sys(r uuid, msg text) returns void
language sql security definer set search_path = public as $$
  insert into public.wp_messages (room_id, kind, body) values (r, 'system', left(msg, 500));
$$;

-- límite de acciones por persona en ventanas de 10 s (true = puede seguir)
create or replace function public.wp_rate(r uuid, kind text, lim int) returns boolean
language plpgsql security definer set search_path = public as $$
declare m public.wp_members;
begin
  select * into m from public.wp_members where room_id = r and user_id = auth.uid() for update;
  if not found then return false; end if;
  if m.rl_at < now() - interval '10 seconds' then
    update public.wp_members set rl_at = now(), rl_ctl = case when kind='ctl' then 1 else 0 end,
           rl_msg = case when kind='msg' then 1 else 0 end where room_id = r and user_id = auth.uid();
    return true;
  end if;
  if kind = 'ctl' then
    if m.rl_ctl >= lim then return false; end if;
    update public.wp_members set rl_ctl = rl_ctl + 1 where room_id = r and user_id = auth.uid();
  else
    if m.rl_msg >= lim then return false; end if;
    update public.wp_members set rl_msg = rl_msg + 1 where room_id = r and user_id = auth.uid();
  end if;
  return true;
end $$;

-- limpieza: termina salas sin nadie hace 30 min (o con más de 24 h) y borra las terminadas hace más de 1 día
create or replace function public.wp_cleanup() returns void
language plpgsql security definer set search_path = public as $$
begin
  update public.wp_rooms r set status = 'ended', ended_at = now()
   where r.status = 'open'
     and (r.created_at < now() - interval '24 hours'
          or (r.last_active < now() - interval '30 minutes'
              and not exists (select 1 from public.wp_members m where m.room_id = r.id and m.state = 'in'
                              and m.last_seen > now() - interval '10 minutes')));
  delete from public.wp_rooms where status = 'ended' and coalesce(ended_at, last_active) < now() - interval '1 day';
  delete from public.wp_attempts where at < now() - interval '1 hour';
end $$;

-- fila de la sala, verificando que yo esté adentro
create or replace function public.wp_need(r uuid) returns public.wp_rooms
language plpgsql security definer set search_path = public as $$
declare x public.wp_rooms;
begin
  if auth.uid() is null then raise exception 'Tenés que iniciar sesión' using errcode = '28000'; end if;
  select * into x from public.wp_rooms where id = r for update;
  if not found or x.status <> 'open' then raise exception 'La Watch Party terminó' using errcode = 'P0002'; end if;
  if not exists (select 1 from public.wp_members where room_id = r and user_id = auth.uid() and state = 'in') then
    raise exception 'No estás en esta sala' using errcode = '42501';
  end if;
  return x;
end $$;

create or replace function public.wp_new_code() returns text language plpgsql volatile as $$
declare abc text := 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'; c text; i int;
begin
  loop
    c := '';
    for i in 1..8 loop c := c || substr(abc, 1 + floor(random() * length(abc))::int, 1); end loop;
    exit when not exists (select 1 from public.wp_rooms where code = c);
  end loop;
  return c;
end $$;

-- 4. Funciones que usa la web -------------------------------------------

-- crear sala (devuelve la sala)
create or replace function public.wp_create(p_title text, p_season int, p_episode int, p_name text, p_avatar text,
  p_privacy text default 'link', p_guest_control boolean default false, p_chat boolean default true,
  p_late boolean default true, p_max int default 8)
returns public.wp_rooms language plpgsql security definer set search_path = public as $$
declare x public.wp_rooms;
begin
  if auth.uid() is null then raise exception 'Tenés que iniciar sesión' using errcode = '28000'; end if;
  if coalesce(btrim(p_title), '') = '' or char_length(p_title) > 80 then raise exception 'Título inválido'; end if;
  perform public.wp_cleanup();
  -- máximo 3 salas abiertas creadas por la misma persona
  if (select count(*) from public.wp_rooms where host_id = auth.uid() and status = 'open') >= 3 then
    update public.wp_rooms set status = 'ended', ended_at = now()
     where id = (select id from public.wp_rooms where host_id = auth.uid() and status = 'open' order by last_active asc limit 1);
  end if;
  insert into public.wp_rooms (code, host_id, title_id, season, episode, privacy, guest_control, chat_on, late_join, max_people)
  values (public.wp_new_code(), auth.uid(), p_title, p_season, p_episode,
          case when p_privacy = 'private' then 'private' else 'link' end,
          coalesce(p_guest_control, false), coalesce(p_chat, true), coalesce(p_late, true),
          least(20, greatest(2, coalesce(p_max, 8))))
  returning * into x;
  insert into public.wp_members (room_id, user_id, name, avatar)
  values (x.id, auth.uid(), public.wp_clean_name(p_name), public.wp_clean_avatar(p_avatar));
  perform public.wp_sys(x.id, public.wp_clean_name(p_name) || ' creó la sala');
  return x;
end $$;

-- vista previa por código (pantalla de ingreso). No hace falta ser miembro.
create or replace function public.wp_peek(p_code text)
returns json language plpgsql security definer set search_path = public as $$
declare x public.wp_rooms; c text := upper(regexp_replace(coalesce(p_code, ''), '[^A-Za-z0-9]', '', 'g'));
        me text; n int; hn text; ha text;
begin
  if auth.uid() is null then raise exception 'Tenés que iniciar sesión' using errcode = '28000'; end if;
  if (select count(*) from public.wp_attempts where user_id = auth.uid() and at > now() - interval '1 minute') >= 20 then
    raise exception 'Demasiados intentos. Esperá un minuto.' using errcode = '54000';
  end if;
  insert into public.wp_attempts (user_id) values (auth.uid());
  perform public.wp_cleanup();
  select * into x from public.wp_rooms where code = c;
  if not found then return json_build_object('found', false); end if;
  select state into me from public.wp_members where room_id = x.id and user_id = auth.uid();
  select count(*) into n from public.wp_members where room_id = x.id and state = 'in';
  select name, avatar into hn, ha from public.wp_members where room_id = x.id and user_id = x.host_id;
  return json_build_object('found', true, 'id', x.id, 'code', x.code, 'status', x.status, 'title_id', x.title_id,
    'season', x.season, 'episode', x.episode, 'started', x.started, 'privacy', x.privacy, 'locked', x.locked,
    'late_join', x.late_join, 'max_people', x.max_people, 'count', n, 'host_name', hn, 'host_avatar', ha, 'me', me,
    'is_host', x.host_id = auth.uid());
end $$;

-- entrar (o volver a entrar) a una sala. Devuelve mi estado: 'in' o 'pending'.
create or replace function public.wp_join(p_code text, p_name text, p_avatar text)
returns json language plpgsql security definer set search_path = public as $$
declare x public.wp_rooms; c text := upper(regexp_replace(coalesce(p_code, ''), '[^A-Za-z0-9]', '', 'g'));
        m public.wp_members; n int; st text; isnew boolean;
begin
  if auth.uid() is null then raise exception 'Tenés que iniciar sesión' using errcode = '28000'; end if;
  select * into x from public.wp_rooms where code = c for update;
  if not found or x.status <> 'open' then raise exception 'La Watch Party terminó o el enlace ya no está disponible' using errcode = 'P0002'; end if;
  select * into m from public.wp_members where room_id = x.id and user_id = auth.uid();
  isnew := not found;
  if found and m.state = 'kicked' then raise exception 'El anfitrión te sacó de esta sala' using errcode = '42501'; end if;
  if found and m.state in ('in', 'pending') then
    update public.wp_members set last_seen = now(), name = public.wp_clean_name(p_name), avatar = public.wp_clean_avatar(p_avatar)
     where room_id = x.id and user_id = auth.uid();
    return json_build_object('id', x.id, 'state', m.state);
  end if;
  -- quien vuelve (state = left) o alguien nuevo
  if x.host_id <> auth.uid() then
    if x.locked then raise exception 'La sala está cerrada' using errcode = '42501'; end if;
    if x.started and not x.late_join and isnew then raise exception 'La reproducción ya empezó y la sala no admite gente nueva' using errcode = '42501'; end if;
    select count(*) into n from public.wp_members where room_id = x.id and state = 'in';
    if n >= x.max_people then raise exception 'La sala está llena' using errcode = '53400'; end if;
  end if;
  st := case when x.privacy = 'private' and x.host_id <> auth.uid() and isnew then 'pending' else 'in' end;
  insert into public.wp_members (room_id, user_id, name, avatar, state)
  values (x.id, auth.uid(), public.wp_clean_name(p_name), public.wp_clean_avatar(p_avatar), st)
  on conflict (room_id, user_id) do update set state = excluded.state, name = excluded.name, avatar = excluded.avatar,
       last_seen = now(), joined_at = case when wp_members.state = 'left' then wp_members.joined_at else now() end;
  if st = 'in' then
    perform public.wp_sys(x.id, public.wp_clean_name(p_name) || ' se unió a la sala');
    update public.wp_rooms set last_active = now() where id = x.id;
  end if;
  return json_build_object('id', x.id, 'state', st);
end $$;

-- solicitudes de quienes esperan para entrar (sala privada): solo el anfitrión las ve
create or replace function public.wp_pending(r uuid)
returns table (user_id uuid, name text, avatar text) language plpgsql security definer set search_path = public as $$
begin
  if not exists (select 1 from public.wp_rooms where id = r and host_id = auth.uid()) then return; end if;
  return query select m.user_id, m.name, m.avatar from public.wp_members m where m.room_id = r and m.state = 'pending' order by m.joined_at;
end $$;

create or replace function public.wp_admit(r uuid, p_user uuid, p_ok boolean)
returns void language plpgsql security definer set search_path = public as $$
declare x public.wp_rooms; nm text; n int;
begin
  x := public.wp_need(r);
  if x.host_id <> auth.uid() then raise exception 'Solo el anfitrión puede aceptar gente' using errcode = '42501'; end if;
  select name into nm from public.wp_members where room_id = r and user_id = p_user and state = 'pending';
  if not found then return; end if;
  if p_ok then
    select count(*) into n from public.wp_members where room_id = r and state = 'in';
    if n >= x.max_people then raise exception 'La sala está llena' using errcode = '53400'; end if;
    update public.wp_members set state = 'in', last_seen = now() where room_id = r and user_id = p_user;
    perform public.wp_sys(r, nm || ' se unió a la sala');
  else
    update public.wp_members set state = 'kicked' where room_id = r and user_id = p_user;
  end if;
end $$;

-- latido: "sigo acá" (cada ~20 s). También pasa el anfitrión a otro si el actual desapareció.
create or replace function public.wp_ping(r uuid)
returns json language plpgsql security definer set search_path = public as $$
declare x public.wp_rooms; hs timestamptz; nh uuid; nm text;
begin
  if auth.uid() is null then return json_build_object('ok', false); end if;
  update public.wp_members set last_seen = now() where room_id = r and user_id = auth.uid() and state in ('in', 'pending');
  if not found then return json_build_object('ok', false); end if;
  select * into x from public.wp_rooms where id = r;
  if not found or x.status <> 'open' then return json_build_object('ok', false, 'ended', true); end if;
  -- el anfitrión no da señales hace más de 60 s: pasa al que entró primero de los que siguen conectados
  select last_seen into hs from public.wp_members where room_id = r and user_id = x.host_id and state = 'in';
  if hs is null or hs < now() - interval '60 seconds' then
    select user_id, name into nh, nm from public.wp_members
     where room_id = r and state = 'in' and user_id <> x.host_id and last_seen > now() - interval '40 seconds'
     order by joined_at limit 1;
    if nh is not null then
      update public.wp_rooms set host_id = nh, rev = rev + 1 where id = r and host_id = x.host_id;
      if found then perform public.wp_sys(r, nm || ' ahora es el anfitrión'); end if;
    end if;
  end if;
  return json_build_object('ok', true, 'now', public.wp_now());
end $$;

-- controlar la reproducción. p_action: play | pause | seek | episode | content | start
drop function if exists public.wp_control(uuid, text, double precision, bigint, int, int);
create or replace function public.wp_control(r uuid, p_action text, p_pos double precision, p_rev bigint,
  p_season int default null, p_episode int default null, p_title text default null)
returns public.wp_rooms language plpgsql security definer set search_path = public as $$
declare x public.wp_rooms; nm text; p double precision := greatest(0, least(coalesce(p_pos, 0), 86400));
begin
  x := public.wp_need(r);
  if x.host_id <> auth.uid() and not x.guest_control then
    raise exception 'Solo el anfitrión puede controlar la reproducción' using errcode = '42501';
  end if;
  if p_action = 'content' and x.host_id <> auth.uid() then
    raise exception 'Solo el anfitrión puede cambiar lo que se mira' using errcode = '42501';
  end if;
  if not public.wp_rate(r, 'ctl', 12) then raise exception 'Muchas acciones seguidas. Esperá un momento.' using errcode = '54000'; end if;
  select name into nm from public.wp_members where room_id = r and user_id = auth.uid();
  if p_action = 'play' then
    update public.wp_rooms set paused = false, pos = p, at = clock_timestamp(), rev = rev + 1, started = true, last_active = now()
     where id = r returning * into x;
    perform public.wp_sys(r, nm || ' reanudó la reproducción');
  elsif p_action = 'pause' then
    update public.wp_rooms set paused = true, pos = p, at = clock_timestamp(), rev = rev + 1, last_active = now()
     where id = r returning * into x;
    perform public.wp_sys(r, nm || ' pausó la reproducción');
  elsif p_action = 'seek' then
    update public.wp_rooms set pos = p, at = clock_timestamp(), rev = rev + 1, last_active = now()
     where id = r returning * into x;
  elsif p_action = 'start' then
    update public.wp_rooms set started = true, paused = false, pos = p, at = clock_timestamp(), rev = rev + 1, last_active = now()
     where id = r returning * into x;
    perform public.wp_sys(r, nm || ' empezó la reproducción');
  elsif p_action = 'episode' then
    if p_season is null or p_episode is null then raise exception 'Falta el capítulo'; end if;
    update public.wp_rooms set season = p_season, episode = p_episode, pos = 0, paused = false, started = true,
           at = clock_timestamp(), rev = rev + 1, last_active = now()
     where id = r returning * into x;
    perform public.wp_sys(r, nm || ' pasó al T' || p_season || ':E' || p_episode);
  elsif p_action = 'content' then
    if coalesce(btrim(p_title), '') = '' or char_length(p_title) > 80 then raise exception 'Título inválido'; end if;
    update public.wp_rooms set title_id = p_title, season = p_season, episode = p_episode, pos = 0, paused = true, started = false,
           at = clock_timestamp(), rev = rev + 1, last_active = now()
     where id = r returning * into x;
    perform public.wp_sys(r, nm || ' cambió lo que están mirando');
  else
    raise exception 'Acción inválida';
  end if;
  return x;
end $$;

create or replace function public.wp_send(r uuid, p_body text)
returns void language plpgsql security definer set search_path = public as $$
declare x public.wp_rooms; m public.wp_members; b text := btrim(regexp_replace(coalesce(p_body, ''), '[\u0000-\u0008\u000b-\u001f]', '', 'g'));
begin
  x := public.wp_need(r);
  if not x.chat_on then raise exception 'El chat está desactivado' using errcode = '42501'; end if;
  select * into m from public.wp_members where room_id = r and user_id = auth.uid();
  if m.muted then raise exception 'El anfitrión te silenció en el chat' using errcode = '42501'; end if;
  if b = '' then return; end if;
  if char_length(b) > 300 then raise exception 'El mensaje es muy largo (máximo 300 caracteres)'; end if;
  if not public.wp_rate(r, 'msg', 6) then raise exception 'Estás mandando mensajes muy rápido' using errcode = '54000'; end if;
  insert into public.wp_messages (room_id, user_id, name, avatar, body) values (r, auth.uid(), m.name, m.avatar, b);
  update public.wp_rooms set last_active = now() where id = r;
end $$;

-- opciones de la sala (solo anfitrión)
create or replace function public.wp_settings(r uuid, p_guest_control boolean, p_chat boolean, p_late boolean,
  p_max int, p_locked boolean, p_privacy text)
returns public.wp_rooms language plpgsql security definer set search_path = public as $$
declare x public.wp_rooms;
begin
  x := public.wp_need(r);
  if x.host_id <> auth.uid() then raise exception 'Solo el anfitrión puede cambiar las opciones' using errcode = '42501'; end if;
  update public.wp_rooms set guest_control = coalesce(p_guest_control, guest_control), chat_on = coalesce(p_chat, chat_on),
         late_join = coalesce(p_late, late_join), max_people = least(20, greatest(2, coalesce(p_max, max_people))),
         locked = coalesce(p_locked, locked),
         privacy = case when p_privacy in ('link','private') then p_privacy else privacy end, last_active = now()
   where id = r returning * into x;
  return x;
end $$;

-- nuevo código de invitación: el enlace anterior deja de servir
create or replace function public.wp_new_invite(r uuid)
returns public.wp_rooms language plpgsql security definer set search_path = public as $$
declare x public.wp_rooms;
begin
  x := public.wp_need(r);
  if x.host_id <> auth.uid() then raise exception 'Solo el anfitrión puede hacer esto' using errcode = '42501'; end if;
  update public.wp_rooms set code = public.wp_new_code() where id = r returning * into x;
  return x;
end $$;

-- acciones sobre otra persona: kick | mute | unmute | host
create or replace function public.wp_member(r uuid, p_user uuid, p_action text)
returns void language plpgsql security definer set search_path = public as $$
declare x public.wp_rooms; nm text;
begin
  x := public.wp_need(r);
  if x.host_id <> auth.uid() then raise exception 'Solo el anfitrión puede hacer esto' using errcode = '42501'; end if;
  if p_user = auth.uid() then raise exception 'No podés hacer eso con vos mismo'; end if;
  select name into nm from public.wp_members where room_id = r and user_id = p_user and state = 'in';
  if not found then raise exception 'Esa persona ya no está en la sala'; end if;
  if p_action = 'kick' then
    update public.wp_members set state = 'kicked' where room_id = r and user_id = p_user;
    perform public.wp_sys(r, nm || ' fue retirado de la sala');
  elsif p_action = 'mute' then
    update public.wp_members set muted = true where room_id = r and user_id = p_user;
  elsif p_action = 'unmute' then
    update public.wp_members set muted = false where room_id = r and user_id = p_user;
  elsif p_action = 'host' then
    update public.wp_rooms set host_id = p_user, rev = rev + 1 where id = r;
    perform public.wp_sys(r, nm || ' ahora es el anfitrión');
  else
    raise exception 'Acción inválida';
  end if;
end $$;

-- salir de la sala. Si sale el anfitrión, pasa al que entró primero; si no queda nadie, la sala termina.
create or replace function public.wp_leave(r uuid)
returns void language plpgsql security definer set search_path = public as $$
declare x public.wp_rooms; nm text; nh uuid; nhn text;
begin
  select * into x from public.wp_rooms where id = r for update;
  if not found then return; end if;
  update public.wp_members set state = 'left' where room_id = r and user_id = auth.uid() and state in ('in','pending')
  returning name into nm;
  if nm is null or x.status <> 'open' then return; end if;
  perform public.wp_sys(r, nm || ' salió de la sala');
  if x.host_id = auth.uid() then
    select user_id, name into nh, nhn from public.wp_members where room_id = r and state = 'in'
     order by (last_seen > now() - interval '40 seconds') desc, joined_at limit 1;
    if nh is null then
      update public.wp_rooms set status = 'ended', ended_at = now() where id = r;
    else
      update public.wp_rooms set host_id = nh, rev = rev + 1 where id = r;
      perform public.wp_sys(r, nhn || ' ahora es el anfitrión');
    end if;
  end if;
end $$;

-- terminar la Watch Party para todos (solo anfitrión)
create or replace function public.wp_end(r uuid)
returns void language plpgsql security definer set search_path = public as $$
declare x public.wp_rooms;
begin
  x := public.wp_need(r);
  if x.host_id <> auth.uid() then raise exception 'Solo el anfitrión puede terminar la sala' using errcode = '42501'; end if;
  perform public.wp_sys(r, 'El anfitrión terminó la Watch Party');
  update public.wp_rooms set status = 'ended', ended_at = now(), paused = true, rev = rev + 1 where id = r;
end $$;

-- 5. Permisos ------------------------------------------------------------
revoke all on public.wp_rooms, public.wp_members, public.wp_messages, public.wp_attempts from anon;
grant select on public.wp_rooms, public.wp_members, public.wp_messages to authenticated;
revoke execute on function public.wp_sys(uuid, text), public.wp_rate(uuid, text, int), public.wp_cleanup(),
  public.wp_need(uuid), public.wp_new_code() from public, anon, authenticated;
grant execute on function public.wp_now(), public.wp_create(text, int, int, text, text, text, boolean, boolean, boolean, int),
  public.wp_peek(text), public.wp_join(text, text, text), public.wp_pending(uuid), public.wp_admit(uuid, uuid, boolean),
  public.wp_ping(uuid), public.wp_control(uuid, text, double precision, bigint, int, int, text), public.wp_send(uuid, text),
  public.wp_settings(uuid, boolean, boolean, boolean, int, boolean, text), public.wp_new_invite(uuid),
  public.wp_member(uuid, uuid, text), public.wp_leave(uuid), public.wp_end(uuid), public.wp_is_member(uuid)
  to authenticated;

-- 6. Tiempo real ------------------------------------------------------------
do $$ begin
  begin alter publication supabase_realtime add table public.wp_rooms;    exception when duplicate_object then null; end;
  begin alter publication supabase_realtime add table public.wp_members;  exception when duplicate_object then null; end;
  begin alter publication supabase_realtime add table public.wp_messages; exception when duplicate_object then null; end;
end $$;
