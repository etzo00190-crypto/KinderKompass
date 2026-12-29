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


-- Serialize child creation and prevent duplicate active profiles for the same
-- first name and institution within one family.
create unique index if not exists children_active_name_school_uidx
  on public.children (family_id, lower(trim(first_name)), lower(trim(school_or_daycare)))
  where archived_at is null;

create or replace function public.create_family_child(
  p_first_name text,
  p_school_or_daycare text default ''
)
returns uuid
language plpgsql
security definer
set search_path = public
as $$
declare
  current_family uuid;
  new_child_id uuid;
begin
  if auth.uid() is null then raise exception 'Bitte zuerst anmelden.'; end if;
  select fm.family_id into current_family
  from public.family_members fm
  where fm.user_id = auth.uid()
  limit 1;
  if current_family is null then raise exception 'Du bist noch mit keiner Familie verbunden.'; end if;
  if nullif(trim(p_first_name), '') is null then raise exception 'Bitte einen Vornamen eingeben.'; end if;

  perform 1 from public.families where id = current_family for update;

  if exists (
    select 1 from public.children c
    where c.family_id = current_family
      and c.archived_at is null
      and lower(trim(c.first_name)) = lower(trim(p_first_name))
      and lower(trim(c.school_or_daycare)) = lower(trim(coalesce(p_school_or_daycare, '')))
  ) then
    raise exception 'Dieses Kinderprofil ist bereits vorhanden.';
  end if;

  insert into public.children(family_id, first_name, school_or_daycare)
  values (current_family, trim(p_first_name), coalesce(trim(p_school_or_daycare), ''))
  returning id into new_child_id;
  return new_child_id;
end;
$$;

revoke all on function public.create_family_child(text, text) from public;
grant execute on function public.create_family_child(text, text) to authenticated;
