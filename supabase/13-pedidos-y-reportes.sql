-- =====================================================================
-- REALITY VAULT · "Avisame", reportes de problemas y pedidos de títulos
-- Pegalo entero en Supabase → SQL Editor → New query → Run.
-- Se puede correr más de una vez: no borra nada.
-- =====================================================================

-- "Avisame cuando salga"
create table if not exists public.rv_avisame (
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  title_id text not null check (char_length(title_id) <= 80),
  created_at timestamptz not null default now(),
  primary key (user_id, title_id)
);

-- "Avisar un problema" desde el reproductor
create table if not exists public.rv_reportes (
  id bigint generated always as identity primary key,
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  title_id text not null check (char_length(title_id) <= 80),
  season int, episode int,
  kind text not null check (char_length(kind) <= 60),
  note text not null default '' check (char_length(note) <= 400),
  at_sec int, device text not null default '' check (char_length(device) <= 60),
  status text not null default 'abierto' check (status in ('abierto','listo')),
  seen boolean not null default false,
  created_at timestamptz not null default now()
);

-- "Pedir un título"
create table if not exists public.rv_pedidos (
  id bigint generated always as identity primary key,
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  name text not null check (char_length(name) between 2 and 90),
  norm text not null check (char_length(norm) between 1 and 90),
  status text not null default 'abierto' check (status in ('abierto','listo','no')),
  title_id text, seen boolean not null default false,
  created_at timestamptz not null default now(),
  unique (user_id, norm)
);

alter table public.rv_avisame  enable row level security;
alter table public.rv_reportes enable row level security;
alter table public.rv_pedidos  enable row level security;

-- Cada cuenta ve y maneja solo lo suyo; la cuenta admin ve los reportes y pedidos de todos.
drop policy if exists "mis avisos" on public.rv_avisame;
create policy "mis avisos" on public.rv_avisame for all using (auth.uid() = user_id) with check (auth.uid() = user_id);

drop policy if exists "ver reportes" on public.rv_reportes;
drop policy if exists "crear reporte" on public.rv_reportes;
drop policy if exists "admin reportes" on public.rv_reportes;
create policy "ver reportes"   on public.rv_reportes for select using (auth.uid() = user_id);
create policy "crear reporte"  on public.rv_reportes for insert with check (auth.uid() = user_id and status = 'abierto' and not seen);
create policy "admin reportes" on public.rv_reportes for all using (public.is_admin()) with check (public.is_admin());

drop policy if exists "ver pedidos" on public.rv_pedidos;
drop policy if exists "crear pedido" on public.rv_pedidos;
drop policy if exists "quitar pedido" on public.rv_pedidos;
drop policy if exists "admin pedidos" on public.rv_pedidos;
create policy "ver pedidos"   on public.rv_pedidos for select using (auth.uid() = user_id);
create policy "crear pedido"  on public.rv_pedidos for insert with check (auth.uid() = user_id and status = 'abierto' and title_id is null and not seen);
create policy "quitar pedido" on public.rv_pedidos for delete using (auth.uid() = user_id);
create policy "admin pedidos" on public.rv_pedidos for all using (public.is_admin()) with check (public.is_admin());

revoke all on public.rv_avisame, public.rv_reportes, public.rv_pedidos from anon;
grant select, insert, update, delete on public.rv_avisame, public.rv_reportes, public.rv_pedidos to authenticated;

-- Tope por cuenta y por día, para que nadie llene la base.
create or replace function public.rv_tope() returns trigger language plpgsql security definer set search_path = public as $$
declare n int;
begin
  execute format('select count(*) from public.%I where user_id = $1 and created_at > now() - interval ''1 day''', tg_table_name) into n using new.user_id;
  if n >= tg_argv[0]::int then raise exception 'tope diario'; end if;
  return new;
end $$;
revoke all on function public.rv_tope() from public, anon, authenticated;
drop trigger if exists rv_tope on public.rv_reportes;
create trigger rv_tope before insert on public.rv_reportes for each row execute function public.rv_tope('20');
drop trigger if exists rv_tope on public.rv_pedidos;
create trigger rv_tope before insert on public.rv_pedidos for each row execute function public.rv_tope('20');
drop trigger if exists rv_tope on public.rv_avisame;
create trigger rv_tope before insert on public.rv_avisame for each row execute function public.rv_tope('100');

-- Lo más pedido: solo nombre y cantidad, nunca quién lo pidió.
create or replace function public.rv_pedidos_top()
returns table (norm text, name text, n bigint, mine boolean)
language sql stable security definer set search_path = public as $$
  select p.norm, mode() within group (order by p.name), count(*), coalesce(bool_or(p.user_id = auth.uid()), false)
  from public.rv_pedidos p where p.status = 'abierto' group by p.norm order by count(*) desc, max(p.created_at) desc limit 40;
$$;
revoke all on function public.rv_pedidos_top() from public;
grant execute on function public.rv_pedidos_top() to anon, authenticated;

-- Marca como leído un aviso propio ("ya está arreglado", "ya lo subieron").
create or replace function public.rv_visto(que text, fila bigint) returns void
language plpgsql security definer set search_path = public as $$
begin
  if que = 'reporte' then update public.rv_reportes set seen = true where id = fila and user_id = auth.uid();
  elsif que = 'pedido' then update public.rv_pedidos set seen = true where id = fila and user_id = auth.uid(); end if;
end $$;
revoke all on function public.rv_visto(text, bigint) from public, anon;
grant execute on function public.rv_visto(text, bigint) to authenticated;

select 'Listo: ya funcionan Avisame, los reportes y los pedidos' as resultado;
