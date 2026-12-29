-- Shared child profiles: archive instead of permanently deleting family records.
alter table public.children
  add column if not exists archived_at timestamptz;

create index if not exists children_active_family_idx
  on public.children(family_id, created_at)
  where archived_at is null;

drop policy if exists "members manage children" on public.children;
drop policy if exists "children members can select" on public.children;
drop policy if exists "children members can insert" on public.children;
drop policy if exists "children members can update" on public.children;

create policy "children members can select" on public.children
for select to authenticated using (public.is_family_member(family_id));
create policy "children members can insert" on public.children
for insert to authenticated with check (public.is_family_member(family_id));
create policy "children members can update" on public.children
for update to authenticated using (public.is_family_member(family_id))
with check (public.is_family_member(family_id));
