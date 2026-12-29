-- REALITY VAULT · usuarios del equipo (crean y editan contenido; no borran ni tocan lo visual)
-- Pegalo entero en Supabase → SQL Editor → New query → Run. Se puede correr más de una vez.
create table if not exists public.rv_editores (
  user_id uuid primary key references auth.users(id) on delete cascade,
  email text not null,
  created_at timestamptz not null default now()
);
alter table public.rv_editores enable row level security; -- sin políticas: solo por las funciones

create or replace function public.is_editor() returns boolean language sql stable security definer set search_path = public as $$
  select exists (select 1 from public.rv_editores where user_id = auth.uid());
$$;
grant execute on function public.is_editor() to anon, authenticated;

create or replace function public.rv_editor_add(p_email text) returns void language plpgsql security definer set search_path = public as $$
declare u uuid;
begin
  if not public.is_admin() then raise exception 'solo admin'; end if;
  select id into u from auth.users where lower(email) = lower(trim(p_email));
  if u is null then raise exception 'no hay ninguna cuenta con ese mail'; end if;
  insert into public.rv_editores (user_id, email) values (u, lower(trim(p_email))) on conflict (user_id) do nothing;
end $$;
create or replace function public.rv_editor_quitar(p_id uuid) returns void language plpgsql security definer set search_path = public as $$
begin
  if not public.is_admin() then raise exception 'solo admin'; end if;
  delete from public.rv_editores where user_id = p_id;
end $$;
create or replace function public.rv_editor_lista() returns table (user_id uuid, email text) language plpgsql stable security definer set search_path = public as $$
begin
  if not public.is_admin() then raise exception 'solo admin'; end if;
  return query select e.user_id, e.email from public.rv_editores e order by e.created_at;
end $$;
grant execute on function public.rv_editor_add(text), public.rv_editor_quitar(uuid), public.rv_editor_lista() to authenticated;

-- Títulos: el equipo crea y edita. No hay permiso de borrar. Banners y "site" siguen solo para admin.
drop policy if exists "equipo crea" on public.titles;
drop policy if exists "equipo edita" on public.titles;
drop policy if exists "equipo ve" on public.titles;
create policy "equipo crea"  on public.titles for insert with check (public.is_editor());
create policy "equipo edita" on public.titles for update using (public.is_editor()) with check (public.is_editor());
create policy "equipo ve"    on public.titles for select using (public.is_editor());

-- true si "nuevo" perdió algún dato que "viejo" tenía cargado
create or replace function public.rv_vacio(v jsonb) returns boolean language sql immutable as $$
  select v is null or v in ('null'::jsonb, '""'::jsonb, '[]'::jsonb, '{}'::jsonb);
$$;
create or replace function public.rv_perdio(viejo jsonb, nuevo jsonb) returns boolean language sql immutable as $$
  select exists (select 1 from jsonb_each(viejo) k
    where k.key not in ('releaseDate','seasons','episodes','extras','featured','_new')
      and not public.rv_vacio(k.value) and public.rv_vacio(nuevo -> k.key));
$$;
create or replace function public.rv_lista(v jsonb) returns jsonb language sql immutable as $$
  select case when jsonb_typeof(v) = 'array' then v else '[]'::jsonb end;
$$;

create or replace function public.rv_cuidar_titulo() returns trigger language plpgsql security definer set search_path = public as $$
declare k text; s jsonb; ns jsonb; e jsonb; ne jsonb; x jsonb; nx jsonb; i int;
  visual text[] := array['poster','backdrop','logo','thumbWide','backdropMobile','backdropTv','previewVideo','previewVideoMobile'];
  banner text[] := array['featured','bannerImage','bannerImageMobile','bannerImageTv'];
begin
  if public.is_admin() or not public.is_editor() then return new; end if;
  -- al guardar (upsert) Postgres pasa primero por acá aunque el título ya exista
  if tg_op = 'INSERT' and exists (select 1 from public.titles where id = new.id) then return new; end if;

  foreach k in array banner loop
    if coalesce(new.data -> k, 'false'::jsonb) not in ('false'::jsonb, '""'::jsonb, 'null'::jsonb)
       and (tg_op = 'INSERT' or new.data -> k is distinct from old.data -> k) then
      raise exception 'Tu usuario no puede cambiar banners ni destacados';
    end if;
    if tg_op = 'UPDATE' and not public.rv_vacio(old.data -> k) and old.data -> k <> 'false'::jsonb
       and new.data -> k is distinct from old.data -> k then
      raise exception 'Tu usuario no puede cambiar banners ni destacados';
    end if;
  end loop;
  if tg_op = 'INSERT' then return new; end if;

  if new.id <> old.id then raise exception 'No se puede cambiar el identificador'; end if;
  foreach k in array visual loop
    if not public.rv_vacio(old.data -> k) and new.data -> k is distinct from old.data -> k then
      raise exception 'Tu usuario no puede cambiar las imágenes que ya están cargadas';
    end if;
  end loop;
  if coalesce(old.data ->> 'status', '') <> 'borrador' and new.data ->> 'status' = 'borrador' then
    raise exception 'Tu usuario no puede despublicar contenido';
  end if;
  if public.rv_perdio(old.data, new.data) then raise exception 'Podés editar, pero no borrar datos que ya están'; end if;

  -- No permitir cambiar enlaces de video ya cargados (Cloudflare R2 u otros)
  foreach k in array array['url','urlTv'] loop
    if not public.rv_vacio(old.data -> k) and new.data -> k is distinct from old.data -> k then
      raise exception 'Tu usuario no puede cambiar los enlaces de video que ya están cargados';
    end if;
  end loop;

  for s in select * from jsonb_array_elements(public.rv_lista(old.data -> 'seasons')) loop
    select t into ns from jsonb_array_elements(public.rv_lista(new.data -> 'seasons')) t where t ->> 'id' is not distinct from s ->> 'id' limit 1;
    if ns is null then raise exception 'Tu usuario no puede borrar temporadas'; end if;
    for e in select * from jsonb_array_elements(public.rv_lista(s -> 'episodes')) loop
      select t into ne from jsonb_array_elements(public.rv_lista(ns -> 'episodes')) t
        where case when e ? 'id' then t ->> 'id' = e ->> 'id' else t ->> 'number' = e ->> 'number' end limit 1;
      if ne is null then raise exception 'Tu usuario no puede borrar capítulos'; end if;
      if public.rv_perdio(e, ne) then raise exception 'Podés editar capítulos, pero no vaciar datos'; end if;
      if not public.rv_vacio(e -> 'thumb') and ne -> 'thumb' is distinct from e -> 'thumb' then
        raise exception 'Tu usuario no puede cambiar las miniaturas que ya están';
      end if;
      foreach k in array array['url','urlTv'] loop
        if not public.rv_vacio(e -> k) and ne -> k is distinct from e -> k then
          raise exception 'Tu usuario no puede cambiar los enlaces de video que ya están cargados';
        end if;
      end loop;
    end loop;
    i := 0;
    for x in select * from jsonb_array_elements(public.rv_lista(s -> 'extras')) loop
      nx := public.rv_lista(ns -> 'extras') -> i;
      if nx is null or public.rv_perdio(x, nx) then raise exception 'Tu usuario no puede borrar extras'; end if;
      i := i + 1;
    end loop;
  end loop;
  return new;
end $$;
drop trigger if exists rv_cuidar_titulo on public.titles;
create trigger rv_cuidar_titulo before insert or update on public.titles for each row execute function public.rv_cuidar_titulo();

select 'Listo: ya podés crear usuarios del equipo' as resultado;
