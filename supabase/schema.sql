-- =====================================================================
-- Mi Passat · esquema de Supabase (PostgreSQL + Storage)
-- Pega este archivo entero en Supabase > SQL Editor > New query > Run.
--
-- Modelo de acceso SIN cuentas de usuario:
--   * Cada móvil crea un "garaje" (UUID) en el primer arranque.
--   * La app envía ese UUID en la cabecera HTTP  x-garage-id  en cada petición.
--   * Las políticas RLS solo dejan leer/escribir filas de ese garaje.
--   * Compartir con tu pareja = darle el código del garaje; su móvil envía el mismo UUID.
-- El UUID (122 bits aleatorios) hace de secreto: quien lo tenga, junto con la clave
-- anónima de la app, puede ver y editar ese garaje. No lo publiques.
-- =====================================================================

-- Garaje activo según la cabecera de la petición.
create or replace function public.request_garage() returns uuid
language sql stable as $$
  select nullif(
    coalesce(current_setting('request.headers', true), '{}')::json ->> 'x-garage-id',
    ''
  )::uuid
$$;

create table if not exists public.garages (
  id          uuid primary key,
  name        text not null default 'Mi Passat',
  plate       text,
  created_at  timestamptz not null default now()
);

-- Las columnas reflejan las tablas Room de la app (app/src/main/java/.../data/local/Entities.kt).
-- Fechas como epochDay (días desde 1970-01-01); updated_at en milisegundos para sincronizar.
create table if not exists public.refuels (
  id               uuid primary key,
  garage_id        uuid not null references public.garages(id) on delete cascade,
  date             bigint not null,
  liters           double precision,
  price_per_liter  double precision,
  total            double precision not null,
  station          text,
  odometer_km      integer,
  full_tank        boolean not null default true,
  pending          boolean not null default false,
  source           text not null default 'MANUAL',
  updated_at       bigint not null,
  deleted          boolean not null default false
);

create table if not exists public.maintenance (
  id            uuid primary key,
  garage_id     uuid not null references public.garages(id) on delete cascade,
  type          text not null,
  date          bigint not null,
  odometer_km   integer,
  cost          double precision,
  workshop      text,
  notes         text,
  details_json  text,
  ticket_photo  text,
  due_date      bigint,
  updated_at    bigint not null,
  deleted       boolean not null default false
);

create table if not exists public.expenses (
  id          uuid primary key,
  garage_id   uuid not null references public.garages(id) on delete cascade,
  category    text not null check (category in ('PARKING', 'PEAJE')),
  date        bigint not null,
  amount      double precision not null,
  place       text,
  notes       text,
  pending     boolean not null default false,
  source      text not null default 'MANUAL',
  updated_at  bigint not null,
  deleted     boolean not null default false
);

create table if not exists public.odometer (
  id          uuid primary key,
  garage_id   uuid not null references public.garages(id) on delete cascade,
  date        bigint not null,
  km          integer not null,
  source      text not null default 'MANUAL',
  updated_at  bigint not null,
  deleted     boolean not null default false
);

create table if not exists public.maintenance_intervals (
  garage_id        uuid not null references public.garages(id) on delete cascade,
  type             text not null,
  interval_km      integer,
  interval_months  integer,
  updated_at       bigint not null,
  primary key (garage_id, type)
);

create table if not exists public.trips (
  id            uuid primary key,
  garage_id     uuid not null references public.garages(id) on delete cascade,
  started_at    bigint not null,
  ended_at      bigint,
  distance_km   double precision,
  start_lat     double precision,
  start_lng     double precision,
  end_lat       double precision,
  end_lng       double precision,
  source        text not null default 'GPS',
  notes         text,
  updated_at    bigint not null,
  deleted       boolean not null default false
);

create table if not exists public.parking (
  id            uuid primary key,
  garage_id     uuid not null references public.garages(id) on delete cascade,
  parked_at     bigint not null,
  lat           double precision not null,
  lng           double precision not null,
  accuracy_m    double precision,
  note          text,
  source        text not null default 'MANUAL',
  updated_at    bigint not null,
  deleted       boolean not null default false
);

create table if not exists public.documents (
  id            uuid primary key,
  garage_id     uuid not null references public.garages(id) on delete cascade,
  kind          text not null,
  title         text not null,
  file_name     text,
  mime          text,
  expires_on    bigint,
  notes         text,
  updated_at    bigint not null,
  deleted       boolean not null default false
);

-- Archivos (fotos de tickets y documentos de la guantera) en Base64. Van en una tabla y no en
-- Storage porque así las mismas políticas RLS con la cabecera x-garage-id los protegen.
create table if not exists public.files (
  garage_id     uuid not null references public.garages(id) on delete cascade,
  path          text not null,
  mime          text,
  data          text not null,
  updated_at    bigint not null,
  deleted       boolean not null default false,
  primary key (garage_id, path)
);

-- Índices para la sincronización incremental ("dame lo cambiado desde X").
create index if not exists refuels_sync     on public.refuels (garage_id, updated_at);
create index if not exists maintenance_sync on public.maintenance (garage_id, updated_at);
create index if not exists expenses_sync    on public.expenses (garage_id, updated_at);
create index if not exists odometer_sync    on public.odometer (garage_id, updated_at);

-- Marca de tiempo del servidor (ms) en cada alta o cambio: la app pide "lo cambiado desde mi
-- última sincronización" con esta columna, así no depende de que los relojes de los móviles cuadren.
create or replace function public.touch_server_at() returns trigger
language plpgsql as $
begin
  new.server_at := (extract(epoch from clock_timestamp()) * 1000)::bigint;
  return new;
end $;

do $
declare t text;
begin
  foreach t in array array['refuels', 'maintenance', 'expenses', 'odometer', 'maintenance_intervals', 'trips', 'parking', 'documents', 'files'] loop
    execute format('alter table public.%1$s add column if not exists server_at bigint not null default 0', t);
    execute format('drop trigger if exists %1$s_server_at on public.%1$s', t);
    execute format('create trigger %1$s_server_at before insert or update on public.%1$s for each row execute function public.touch_server_at()', t);
    execute format('create index if not exists %1$s_server_sync on public.%1$s (garage_id, server_at)', t);
  end loop;
end $;

-- ---------------------------------------------------------------------
-- RLS
-- ---------------------------------------------------------------------
alter table public.garages               enable row level security;
alter table public.refuels               enable row level security;
alter table public.maintenance           enable row level security;
alter table public.expenses              enable row level security;
alter table public.odometer              enable row level security;
alter table public.maintenance_intervals enable row level security;
alter table public.trips                 enable row level security;
alter table public.parking               enable row level security;
alter table public.documents             enable row level security;
alter table public.files                 enable row level security;

drop policy if exists garage_select on public.garages;
drop policy if exists garage_insert on public.garages;
drop policy if exists garage_update on public.garages;
create policy garage_select on public.garages for select using (id = public.request_garage());
create policy garage_insert on public.garages for insert with check (id = public.request_garage());
create policy garage_update on public.garages for update using (id = public.request_garage()) with check (id = public.request_garage());

do $$
declare t text;
begin
  foreach t in array array['refuels', 'maintenance', 'expenses', 'odometer', 'maintenance_intervals', 'trips', 'parking', 'documents', 'files'] loop
    execute format('drop policy if exists %1$s_rw on public.%1$s', t);
    execute format(
      'create policy %1$s_rw on public.%1$s for all using (garage_id = public.request_garage()) with check (garage_id = public.request_garage())',
      t);
  end loop;
end $$;

grant usage on schema public to anon;
grant select, insert, update, delete on
  public.garages, public.refuels, public.maintenance, public.expenses, public.odometer, public.maintenance_intervals,
  public.trips, public.parking, public.documents, public.files
  to anon;

-- ---------------------------------------------------------------------
-- Storage: fotos de tickets y documentos de la guantera digital.
-- Rutas:  <garage_id>/tickets/<uuid>.jpg   ·   <garage_id>/guantera/<uuid>.pdf
-- ---------------------------------------------------------------------
insert into storage.buckets (id, name, public)
values ('garage-files', 'garage-files', false)
on conflict (id) do nothing;

drop policy if exists garage_files_rw on storage.objects;
create policy garage_files_rw on storage.objects for all to anon
  using (bucket_id = 'garage-files' and (storage.foldername(name))[1] = public.request_garage()::text)
  with check (bucket_id = 'garage-files' and (storage.foldername(name))[1] = public.request_garage()::text);
-- Nota: se comprobará en la fase de sincronización que Storage reenvía la cabecera x-garage-id
-- a la base de datos; si no, la subida de archivos usará URLs firmadas generadas por una función.
