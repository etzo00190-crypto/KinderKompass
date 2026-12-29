-- Enforce versioned RPC writes for shared family records.
-- Clients may read records, but cannot bypass save_family_record or soft_delete_family_record.
do $$
declare
  policy_row record;
begin
  for policy_row in
    select schemaname, tablename, policyname
    from pg_policies
    where schemaname = 'public'
      and tablename in ('tasks', 'events', 'documents')
      and cmd in ('INSERT', 'UPDATE', 'DELETE', 'ALL')
  loop
    execute format(
      'drop policy if exists %I on public.%I',
      policy_row.policyname,
      policy_row.tablename
    );
  end loop;
end;
$$;

revoke insert, update, delete on public.tasks, public.events, public.documents from anon, authenticated;

-- Expose family creation and invite acceptance only to authenticated accounts.
revoke all on function public.create_family_with_invite(text) from public;
revoke all on function public.join_family_with_invite(text) from public;
grant execute on function public.create_family_with_invite(text) to authenticated;
grant execute on function public.join_family_with_invite(text) to authenticated;
