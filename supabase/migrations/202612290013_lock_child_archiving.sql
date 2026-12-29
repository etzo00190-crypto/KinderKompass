-- KinderKomPass: serialize child archiving with family membership changes.
-- Do not reveal whether a child exists outside the caller's family.

create or replace function public.archive_family_child(p_child_id uuid)
returns void
language plpgsql
security definer
set search_path = public, auth
as $$
declare
  target_family uuid;
begin
  if auth.uid() is null then
    raise exception 'Bitte zuerst anmelden.';
  end if;

  select c.family_id into target_family
  from public.children c
  join public.family_members fm
    on fm.family_id = c.family_id
   and fm.user_id = auth.uid()
  where c.id = p_child_id;

  if target_family is null then
    raise exception 'Kinderprofil nicht gefunden oder keine Berechtigung.';
  end if;

  -- Use the same family-row lock as join/leave operations.
  perform 1
  from public.families
  where id = target_family
  for update;

  -- Membership may have changed while waiting for the lock.
  if not exists (
    select 1
    from public.family_members
    where family_id = target_family
      and user_id = auth.uid()
  ) then
    raise exception 'Keine Berechtigung für dieses Kinderprofil.';
  end if;

  update public.children
  set archived_at = coalesce(archived_at, now())
  where id = p_child_id
    and family_id = target_family;
end;
$$;

revoke all on function public.archive_family_child(uuid) from public;
grant execute on function public.archive_family_child(uuid) to authenticated;
