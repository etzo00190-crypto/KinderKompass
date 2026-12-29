-- KinderKomPass: restore an archived child profile without changing linked records.
create or replace function public.restore_family_child(p_child_id uuid)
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
  where c.id = p_child_id
    and c.archived_at is not null;

  if target_family is null then
    raise exception 'Archiviertes Kinderprofil nicht gefunden oder keine Berechtigung.';
  end if;

  perform 1 from public.families
  where id = target_family
  for update;

  if not found then
    raise exception 'Familie nicht gefunden.';
  end if;

  if not exists (
    select 1 from public.family_members
    where family_id = target_family and user_id = auth.uid()
  ) then
    raise exception 'Keine Berechtigung für dieses Kinderprofil.';
  end if;

  update public.children
  set archived_at = null
  where id = p_child_id
    and family_id = target_family
    and archived_at is not null;
end;
$$;

revoke all on function public.restore_family_child(uuid) from public, anon;
grant execute on function public.restore_family_child(uuid) to authenticated;
