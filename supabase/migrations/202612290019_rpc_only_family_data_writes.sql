-- KinderKomPass: shared family data is mutated only through guarded RPC functions.
-- Keep direct reads governed by family RLS, but remove every client-side write path.

do $$
declare
  policy_row record;
begin
  for policy_row in
    select schemaname, tablename, policyname
    from pg_policies
    where schemaname = 'public'
      and tablename in ('families', 'family_members', 'children', 'tasks', 'events', 'documents')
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

revoke insert, update, delete on public.families from anon, authenticated;
revoke insert, update, delete on public.family_members from anon, authenticated;
revoke insert, update, delete on public.children from anon, authenticated;
revoke insert, update, delete on public.tasks from anon, authenticated;
revoke insert, update, delete on public.events from anon, authenticated;
revoke insert, update, delete on public.documents from anon, authenticated;
revoke all on public.family_invites from anon, authenticated;

-- The app uses these RPCs for family creation, membership, child profiles,
-- shared record saves, archiving, and soft deletion.
