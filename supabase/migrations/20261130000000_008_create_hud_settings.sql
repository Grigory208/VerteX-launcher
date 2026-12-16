-- hud_settings: облачная синхронизация настроек VertexCore HUD (vertex-core.json).
-- Тумблеры модулей и позиции панелей (drag) переносятся между ПК игрока.
create table if not exists public.hud_settings (
  user_id uuid primary key references auth.users (id) on delete cascade,
  config jsonb not null,
  updated_at timestamptz not null default now()
);

alter table public.hud_settings enable row level security;

drop policy if exists "hud_settings_own_select" on public.hud_settings;
create policy "hud_settings_own_select"
  on public.hud_settings for select
  using (auth.uid() = user_id);

drop policy if exists "hud_settings_own_insert" on public.hud_settings;
create policy "hud_settings_own_insert"
  on public.hud_settings for insert
  with check (auth.uid() = user_id);

drop policy if exists "hud_settings_own_update" on public.hud_settings;
create policy "hud_settings_own_update"
  on public.hud_settings for update
  using (auth.uid() = user_id)
  with check (auth.uid() = user_id);
