-- KinderKomPass: prevent permanent client-side deletion of shared records.
-- All parent accounts must use soft_delete_family_record so deletions sync safely.

do $$
declare
  policy_row record;
begin
  for policy_row in
    select schemaname, tablename, policyname
    from pg_policies
    where schemaname = 'public'
      and tablename in ('tasks', 'events', 'documents')
      and cmd = 'DELETE'
  loop
    execute format(
      'drop policy if exists %I on public.%I',
      policy_row.policyname,
      policy_row.tablename
    );
  end loop;
end;
$$;

-- Keep the controlled soft-delete RPC available only to signed-in family members.
revoke all on function public.soft_delete_family_record(text, uuid, uuid) from public;
grant execute on function public.soft_delete_family_record(text, uuid, uuid) to authenticated;
