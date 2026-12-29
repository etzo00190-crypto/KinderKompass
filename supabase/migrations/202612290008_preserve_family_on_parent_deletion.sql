-- Keep shared family records when one parent account is deleted.
-- Auth-user deletion should detach creator metadata, not cascade-delete records.
alter table public.families alter column created_by drop not null;
alter table public.families drop constraint if exists families_created_by_fkey;
alter table public.families add constraint families_created_by_fkey
  foreign key (created_by) references auth.users(id) on delete set null;

alter table public.tasks alter column created_by drop not null;
alter table public.tasks drop constraint if exists tasks_created_by_fkey;
alter table public.tasks add constraint tasks_created_by_fkey
  foreign key (created_by) references auth.users(id) on delete set null;

alter table public.events alter column created_by drop not null;
alter table public.events drop constraint if exists events_created_by_fkey;
alter table public.events add constraint events_created_by_fkey
  foreign key (created_by) references auth.users(id) on delete set null;

alter table public.documents alter column created_by drop not null;
alter table public.documents drop constraint if exists documents_created_by_fkey;
alter table public.documents add constraint documents_created_by_fkey
  foreign key (created_by) references auth.users(id) on delete set null;

alter table public.family_invites alter column created_by drop not null;
alter table public.family_invites drop constraint if exists family_invites_created_by_fkey;
alter table public.family_invites add constraint family_invites_created_by_fkey
  foreign key (created_by) references auth.users(id) on delete set null;

-- When a membership disappears through account deletion, clean up the family
-- only if no parent remains. The row lock serializes this with invite joins.
create or replace function public.delete_empty_family_after_member_removal()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
begin
  perform 1 from public.families where id = old.family_id for update;
  if not found then return old; end if;
  if not exists (select 1 from public.family_members where family_id = old.family_id) then
    delete from public.families where id = old.family_id;
  end if;
  return old;
end;
$$;
revoke all on function public.delete_empty_family_after_member_removal() from public;
drop trigger if exists delete_empty_family_after_member_removal on public.family_members;
create trigger delete_empty_family_after_member_removal
after delete on public.family_members
for each row execute function public.delete_empty_family_after_member_removal();
