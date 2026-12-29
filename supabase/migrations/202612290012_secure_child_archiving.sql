-- KinderKomPass: archive child profiles only through a membership-checked RPC.
-- Keep child reads available, but prevent clients from directly changing child rows.

do $$
declare
  policy_row record;
begin
  for policy_row in
    select policyname
    from pg_policies
    where schemaname = 'public'
      and tablename = 'children'
      and cmd in ('UPDATE', 'ALL')
  loop
    execute format('drop policy if exists %I on public.children', policy_row.policyname);
  end loop;
end;
$$;

revoke update on public.children from anon, authenticated;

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

  select family_id into target_family
  from public.children
  where id = p_child_id;

  if target_family is null then
    raise exception 'Kinderprofil nicht gefunden.';
  end if;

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
