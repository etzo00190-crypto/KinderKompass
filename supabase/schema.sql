-- Kinderkompass shared-family data model for Supabase
-- Run this script in Supabase SQL Editor after creating a project.

create extension if not exists pgcrypto;

create table if not exists public.families (
  id uuid primary key default gen_random_uuid(),
  name text not null default 'Meine Familie',
  created_by uuid references auth.users(id) on delete set null,
  created_at timestamptz not null default now()
);

create table if not exists public.family_members (
  family_id uuid not null references public.families(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  role text not null default 'parent' check (role in ('parent')),
  joined_at timestamptz not null default now(),
  primary key (family_id, user_id)
);

create table if not exists public.children (
  id uuid primary key default gen_random_uuid(),
  family_id uuid not null references public.families(id) on delete cascade,
  first_name text not null,
  school_or_daycare text not null default '',
  archived_at timestamptz,
  created_at timestamptz not null default now()
);

create table if not exists public.tasks (
  id uuid primary key default gen_random_uuid(),
  family_id uuid not null references public.families(id) on delete cascade,
  title text not null,
  due_date date,
  assigned_to uuid references auth.users(id) on delete set null,
  child_id uuid,
  is_done boolean not null default false,
  recurrence text not null default 'none' check (recurrence in ('none','weekly','monthly','yearly')),
  created_by uuid references auth.users(id) on delete set null,
  created_at timestamptz not null default now()
);

create table if not exists public.events (
  id uuid primary key default gen_random_uuid(),
  family_id uuid not null references public.families(id) on delete cascade,
  title text not null,
  event_date date,
  note text not null default '',
  child_id uuid,
  recurrence text not null default 'none' check (recurrence in ('none','weekly','monthly','yearly')),
  created_by uuid references auth.users(id) on delete set null,
  created_at timestamptz not null default now()
);

create table if not exists public.documents (
  id uuid primary key default gen_random_uuid(),
  family_id uuid not null references public.families(id) on delete cascade,
  title text not null,
  extracted_text text not null default '',
  storage_path text,
  child_id uuid,
  created_by uuid references auth.users(id) on delete set null,
  created_at timestamptz not null default now()
);

create index if not exists family_members_user_idx on public.family_members(user_id);
create index if not exists children_family_idx on public.children(family_id);
create index if not exists tasks_family_due_idx on public.tasks(family_id, due_date);
create index if not exists events_family_date_idx on public.events(family_id, event_date);
create index if not exists documents_family_created_idx on public.documents(family_id, created_at desc);

create or replace function public.is_family_member(target_family uuid)
returns boolean
language sql
stable
security definer
set search_path = public
as $$
  select exists (
    select 1 from public.family_members
    where family_id = target_family and user_id = auth.uid()
  );
$$;

alter table public.families enable row level security;
alter table public.family_members enable row level security;
alter table public.children enable row level security;
alter table public.tasks enable row level security;
alter table public.events enable row level security;
alter table public.documents enable row level security;

drop policy if exists "family members can read their families" on public.families;
create policy "family members can read their families" on public.families
for select using (public.is_family_member(id) or created_by = auth.uid());
drop policy if exists "signed-in users can create families" on public.families;
create policy "signed-in users can create families" on public.families
for insert to authenticated with check (created_by = auth.uid());
drop policy if exists "family parents can update family" on public.families;
create policy "family parents can update family" on public.families
for update using (public.is_family_member(id)) with check (public.is_family_member(id));

drop policy if exists "members can view family membership" on public.family_members;
create policy "members can view family membership" on public.family_members
for select using (public.is_family_member(family_id) or user_id = auth.uid());
drop policy if exists "family creator can add first member" on public.family_members;
create policy "family creator can add first member" on public.family_members
for insert to authenticated with check (
  user_id = auth.uid() and exists (
    select 1 from public.families f where f.id = family_id and f.created_by = auth.uid()
  )
);

drop policy if exists "members manage children" on public.children;
drop policy if exists "children members can insert" on public.children;
drop policy if exists "children members can select" on public.children;
drop policy if exists "children members can update" on public.children;
create policy "children members can select" on public.children
for select to authenticated using (public.is_family_member(family_id));
create policy "children members can update" on public.children
for update to authenticated using (public.is_family_member(family_id))
with check (public.is_family_member(family_id));

drop policy if exists "members manage tasks" on public.tasks;
drop policy if exists "tasks members can insert" on public.tasks;
drop policy if exists "tasks members can update" on public.tasks;
drop policy if exists "tasks members can delete" on public.tasks;
drop policy if exists "tasks members can select" on public.tasks;
create policy "tasks members can select" on public.tasks
for select to authenticated using (public.is_family_member(family_id));
create policy "tasks members can insert" on public.tasks
for insert to authenticated with check (public.is_family_member(family_id) and created_by = auth.uid());
create policy "tasks members can update" on public.tasks
for update to authenticated using (public.is_family_member(family_id))
with check (public.is_family_member(family_id));
create policy "tasks members can delete" on public.tasks
for delete to authenticated using (public.is_family_member(family_id));

drop policy if exists "members manage events" on public.events;
drop policy if exists "events members can insert" on public.events;
drop policy if exists "events members can update" on public.events;
drop policy if exists "events members can delete" on public.events;
drop policy if exists "events members can select" on public.events;
create policy "events members can select" on public.events
for select to authenticated using (public.is_family_member(family_id));
create policy "events members can insert" on public.events
for insert to authenticated with check (public.is_family_member(family_id) and created_by = auth.uid());
create policy "events members can update" on public.events
for update to authenticated using (public.is_family_member(family_id))
with check (public.is_family_member(family_id));
create policy "events members can delete" on public.events
for delete to authenticated using (public.is_family_member(family_id));

drop policy if exists "members manage documents" on public.documents;
drop policy if exists "documents members can insert" on public.documents;
drop policy if exists "documents members can update" on public.documents;
drop policy if exists "documents members can delete" on public.documents;
drop policy if exists "documents members can select" on public.documents;
create policy "documents members can select" on public.documents
for select to authenticated using (public.is_family_member(family_id));
create policy "documents members can insert" on public.documents
for insert to authenticated with check (public.is_family_member(family_id) and created_by = auth.uid());
create policy "documents members can update" on public.documents
for update to authenticated using (public.is_family_member(family_id))
with check (public.is_family_member(family_id));
create policy "documents members can delete" on public.documents
for delete to authenticated using (public.is_family_member(family_id));


-- Secure, single-use invitation codes for the second parent.
create table if not exists public.family_invites (
  id uuid primary key default gen_random_uuid(),
  family_id uuid not null references public.families(id) on delete cascade,
  code_hash text not null unique,
  created_by uuid references auth.users(id) on delete set null,
  expires_at timestamptz not null default (now() + interval '7 days'),
  used_at timestamptz,
  created_at timestamptz not null default now()
);
alter table public.family_invites enable row level security;

create or replace function public.create_family_with_invite(p_name text default 'Meine Familie')
returns table(family_id uuid, invite_code text)
language plpgsql
security definer
set search_path = public, extensions
as $$
declare
  new_family_id uuid;
  new_code text;
begin
  if auth.uid() is null then raise exception 'Bitte zuerst anmelden.'; end if;
  if exists (select 1 from public.family_members where user_id = auth.uid()) then
    raise exception 'Du bist bereits mit einer Familie verbunden.';
  end if;
  insert into public.families(name, created_by)
  values (coalesce(nullif(trim(p_name), ''), 'Meine Familie'), auth.uid())
  returning id into new_family_id;
  insert into public.family_members(family_id, user_id)
  values (new_family_id, auth.uid());
  new_code := upper(substr(encode(gen_random_bytes(8), 'hex'), 1, 10));
  insert into public.family_invites(family_id, code_hash, created_by)
  values (new_family_id, encode(digest(new_code, 'sha256'), 'hex'), auth.uid());
  return query select new_family_id, new_code;
end;
$$;

create or replace function public.join_family_with_invite(p_code text)
returns uuid
language plpgsql
security definer
set search_path = public, extensions
as $$
declare
  invite_row public.family_invites%rowtype;
  target_family uuid;
  member_count integer;
begin
  if auth.uid() is null then raise exception 'Bitte zuerst anmelden.'; end if;
  if exists (select 1 from public.family_members where user_id = auth.uid()) then
    raise exception 'Dein Konto ist bereits mit einer Familie verbunden.';
  end if;

  select family_id into target_family
  from public.family_invites
  where code_hash = encode(digest(upper(trim(p_code)), 'sha256'), 'hex')
    and used_at is null and expires_at > now();

  if target_family is null then
    raise exception 'Einladungscode ungültig oder abgelaufen.';
  end if;

  -- Gleiche Sperrreihenfolge wie create_family_invite: zuerst Familie, dann Einladung.
  perform 1 from public.families where id = target_family for update;

  select * into invite_row
  from public.family_invites
  where family_id = target_family
    and code_hash = encode(digest(upper(trim(p_code)), 'sha256'), 'hex')
    and used_at is null and expires_at > now()
  for update;

  if not found then raise exception 'Einladungscode ungültig oder abgelaufen.'; end if;

  select count(*) into member_count
  from public.family_members where family_id = target_family;
  if member_count >= 2 then raise exception 'Diese Familie hat bereits zwei Elternkonten.'; end if;

  insert into public.family_members(family_id, user_id)
  values (target_family, auth.uid());

  update public.family_invites set used_at = now() where id = invite_row.id;
  return target_family;
end;
$$;

grant execute on function public.create_family_with_invite(text) to authenticated;
grant execute on function public.join_family_with_invite(text) to authenticated;

-- Existing family parents can issue a replacement invite while a parent slot is free.
create or replace function public.create_family_invite()
returns table(invite_code text, expires_at timestamptz)
language plpgsql
security definer
set search_path = public, extensions
as $
declare
  current_family uuid;
  member_count integer;
  new_code text;
  new_expiry timestamptz := now() + interval '7 days';
begin
  if auth.uid() is null then raise exception 'Bitte zuerst anmelden.'; end if;
  select fm.family_id into current_family
  from public.family_members fm where fm.user_id = auth.uid() limit 1;
  if current_family is null then raise exception 'Du bist noch mit keiner Familie verbunden.'; end if;
  perform 1 from public.families where id = current_family for update;
  select count(*) into member_count from public.family_members where family_id = current_family;
  if member_count >= 2 then raise exception 'Diese Familie hat bereits zwei Elternkonten.'; end if;
  update public.family_invites set used_at = now()
  where family_id = current_family and used_at is null;
  new_code := upper(substr(encode(gen_random_bytes(8), 'hex'), 1, 10));
  insert into public.family_invites(family_id, code_hash, created_by, expires_at)
  values (current_family, encode(digest(new_code, 'sha256'), 'hex'), auth.uid(), new_expiry);
  return query select new_code, new_expiry;
end;
$;
revoke all on function public.create_family_invite() from public;
grant execute on function public.create_family_invite() to authenticated;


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
  from public.family_members fm where fm.user_id = auth.uid() limit 1;
  if current_family is null then raise exception 'Du bist noch mit keiner Familie verbunden.'; end if;
  if nullif(trim(p_first_name), '') is null then raise exception 'Bitte einen Vornamen eingeben.'; end if;
  perform 1 from public.families where id = current_family for update;
  if exists (
    select 1 from public.children c
    where c.family_id = current_family and c.archived_at is null
      and lower(trim(c.first_name)) = lower(trim(p_first_name))
      and lower(trim(c.school_or_daycare)) = lower(trim(coalesce(p_school_or_daycare, '')))
  ) then raise exception 'Dieses Kinderprofil ist bereits vorhanden.'; end if;
  insert into public.children(family_id, first_name, school_or_daycare)
  values (current_family, trim(p_first_name), coalesce(trim(p_school_or_daycare), ''))
  returning id into new_child_id;
  return new_child_id;
end;
$$;
revoke all on function public.create_family_child(text, text) from public;
grant execute on function public.create_family_child(text, text) to authenticated;

-- A family record can only reference a child belonging to the same family.
alter table public.children
  add constraint children_family_id_id_unique unique (family_id, id);
alter table public.tasks
  add constraint tasks_child_same_family_fk
  foreign key (family_id, child_id) references public.children(family_id, id);
alter table public.events
  add constraint events_child_same_family_fk
  foreign key (family_id, child_id) references public.children(family_id, id);
alter table public.documents
  add constraint documents_child_same_family_fk
  foreign key (family_id, child_id) references public.children(family_id, id);

create or replace function public.save_family_record(
    p_table text,
    p_id uuid,
    p_family_id uuid,
    p_expected_revision integer,
    p_record jsonb
)
returns jsonb
language plpgsql
security definer
set search_path = public, auth
as $$
declare
    v_revision integer;
begin
    if p_table not in ('tasks', 'events', 'documents') then
        raise exception 'Unsupported family record table';
    end if;
    if p_expected_revision < 0 then raise exception 'Invalid expected revision'; end if;
    if not exists (
        select 1 from public.family_members
        where family_id = p_family_id and user_id = auth.uid()
    ) then raise exception 'Not a member of this family'; end if;

    if p_table = 'tasks' then
        insert into public.tasks
            (id, family_id, title, due_date, assigned_to, child_id, is_done, recurrence, created_by, revision, updated_at)
        values
            (p_id, p_family_id, p_record->>'title',
             nullif(p_record->>'due_date', '')::date,
             nullif(p_record->>'assigned_to', '')::uuid,
             nullif(p_record->>'child_id', '')::uuid,
             coalesce((p_record->>'is_done')::boolean, false),
             coalesce(p_record->>'recurrence', 'none'),
             auth.uid(), 1, now())
        on conflict (id) do update set
            title = excluded.title,
            due_date = excluded.due_date,
            assigned_to = excluded.assigned_to,
            child_id = excluded.child_id,
            is_done = excluded.is_done,
            recurrence = excluded.recurrence,
            revision = public.tasks.revision + 1,
            updated_at = now()
        where public.tasks.family_id = p_family_id
          and public.tasks.deleted_at is null
          and public.tasks.revision = p_expected_revision
        returning revision into v_revision;
    elsif p_table = 'events' then
        insert into public.events
            (id, family_id, title, event_date, note, child_id, recurrence, created_by, revision, updated_at)
        values
            (p_id, p_family_id, p_record->>'title',
             nullif(p_record->>'event_date', '')::date,
             coalesce(p_record->>'note', ''),
             nullif(p_record->>'child_id', '')::uuid,
             coalesce(p_record->>'recurrence', 'none'),
             auth.uid(), 1, now())
        on conflict (id) do update set
            title = excluded.title,
            event_date = excluded.event_date,
            note = excluded.note,
            child_id = excluded.child_id,
            recurrence = excluded.recurrence,
            revision = public.events.revision + 1,
            updated_at = now()
        where public.events.family_id = p_family_id
          and public.events.deleted_at is null
          and public.events.revision = p_expected_revision
        returning revision into v_revision;
    else
        insert into public.documents
            (id, family_id, title, extracted_text, child_id, created_by, revision, updated_at)
        values
            (p_id, p_family_id, p_record->>'title',
             coalesce(p_record->>'extracted_text', ''),
             nullif(p_record->>'child_id', '')::uuid,
             auth.uid(), 1, now())
        on conflict (id) do update set
            title = excluded.title,
            extracted_text = excluded.extracted_text,
            child_id = excluded.child_id,
            revision = public.documents.revision + 1,
            updated_at = now()
        where public.documents.family_id = p_family_id
          and public.documents.deleted_at is null
          and public.documents.revision = p_expected_revision
        returning revision into v_revision;
    end if;

    if v_revision is not null then
        return jsonb_build_object('status', 'saved', 'revision', v_revision);
    end if;
    if p_table = 'tasks' then
        select revision into v_revision from public.tasks where id = p_id and family_id = p_family_id and deleted_at is null;
    elsif p_table = 'events' then
        select revision into v_revision from public.events where id = p_id and family_id = p_family_id and deleted_at is null;
    else
        select revision into v_revision from public.documents where id = p_id and family_id = p_family_id and deleted_at is null;
    end if;
    return jsonb_build_object('status', 'conflict', 'revision', v_revision);
end;
$$;
revoke all on function public.save_family_record(text, uuid, uuid, integer, jsonb) from public;
grant execute on function public.save_family_record(text, uuid, uuid, integer, jsonb) to authenticated;


-- Harden parent membership: one family per account, at most two parents,
-- and no direct client-side membership or invite-table mutations.
create unique index if not exists family_members_one_family_per_user_idx
  on public.family_members(user_id);

create or replace function public.enforce_family_parent_limit()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
declare
  current_count integer;
begin
  perform 1 from public.families where id = new.family_id for update;
  if not found then raise exception 'Familie nicht gefunden.'; end if;
  select count(*) into current_count
  from public.family_members where family_id = new.family_id;
  if current_count >= 2 then
    raise exception 'Diese Familie hat bereits zwei Elternkonten.';
  end if;
  return new;
end;
$$;

drop trigger if exists enforce_family_parent_limit_before_insert on public.family_members;
create trigger enforce_family_parent_limit_before_insert
before insert on public.family_members
for each row execute function public.enforce_family_parent_limit();

do $$
declare policy_row record;
begin
  for policy_row in
    select policyname from pg_policies
    where schemaname = 'public' and tablename = 'family_members'
  loop
    execute format('drop policy if exists %I on public.family_members', policy_row.policyname);
  end loop;
end;
$$;

create policy "members can view their family membership" on public.family_members
for select to authenticated
using (public.is_family_member(family_id) or user_id = auth.uid());

do $$
declare policy_row record;
begin
  for policy_row in
    select policyname from pg_policies
    where schemaname = 'public' and tablename = 'family_invites'
  loop
    execute format('drop policy if exists %I on public.family_invites', policy_row.policyname);
  end loop;
end;
$$;

revoke all on function public.enforce_family_parent_limit() from public;


-- Let an authenticated parent leave without exposing direct membership writes.
-- If the last parent leaves, remove the now-orphaned family and its dependent data.
create or replace function public.leave_family()
returns text
language plpgsql
security definer
set search_path = public
as $$
declare
  current_family uuid;
  remaining_members integer;
begin
  if auth.uid() is null then raise exception 'Bitte zuerst anmelden.'; end if;
  select family_id into current_family from public.family_members
  where user_id = auth.uid() limit 1;
  if current_family is null then raise exception 'Dein Konto ist mit keiner Familie verbunden.'; end if;

  -- Serialize leaving against joins and invite creation for this family.
  perform 1 from public.families where id = current_family for update;
  if not found then raise exception 'Familie nicht gefunden.'; end if;

  delete from public.family_members
  where family_id = current_family and user_id = auth.uid();
  select count(*) into remaining_members from public.family_members where family_id = current_family;

  if remaining_members = 0 then
    delete from public.families where id = current_family;
    return 'family_deleted';
  end if;
  return 'left_family';
end;
$$;
revoke all on function public.leave_family() from public;
grant execute on function public.leave_family() to authenticated;

-- Preserve shared family data when an individual parent account is deleted.
-- The family is removed only after its final parent membership disappears.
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


-- Protect shared records from permanent client-side deletion.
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

revoke all on function public.soft_delete_family_record(text, uuid, uuid) from public;
grant execute on function public.soft_delete_family_record(text, uuid, uuid) to authenticated;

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

-- Family metadata is managed only by the authenticated family RPCs.
drop policy if exists "signed-in users can create families" on public.families;
drop policy if exists "family parents can update family" on public.families;
revoke insert, update, delete on public.families from anon, authenticated;

-- The membership helper is only needed by authenticated RLS policies.
revoke all on function public.is_family_member(uuid) from public;
grant execute on function public.is_family_member(uuid) to authenticated;

-- Child profiles can only be archived through the membership-checked RPC.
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

-- KinderKomPass: serialize shared-record writes and soft deletes with family leave.
-- Lock the family row first, then verify membership, matching leave/join operations.

-- KinderKomPass: only parents in the same family may be assigned shared tasks.
-- The family row lock serializes this check with membership changes.

create or replace function public.save_family_record(
    p_table text,
    p_id uuid,
    p_family_id uuid,
    p_expected_revision integer,
    p_record jsonb
)
returns jsonb
language plpgsql
security definer
set search_path = public, auth
as $$
declare
    v_revision integer;
    v_assigned_to uuid;
begin
    if auth.uid() is null then raise exception 'Bitte zuerst anmelden.'; end if;
    if p_table not in ('tasks', 'events', 'documents') then
        raise exception 'Unsupported family record table';
    end if;
    if p_expected_revision < 0 then raise exception 'Invalid expected revision'; end if;

    perform 1 from public.families where id = p_family_id for update;
    if not found then raise exception 'Familie nicht gefunden.'; end if;

    if not exists (
        select 1 from public.family_members
        where family_id = p_family_id and user_id = auth.uid()
    ) then raise exception 'Not a member of this family'; end if;

    if p_table = 'tasks' then
        v_assigned_to := nullif(p_record->>'assigned_to', '')::uuid;
        if v_assigned_to is not null and not exists (
            select 1 from public.family_members
            where family_id = p_family_id and user_id = v_assigned_to
        ) then
            raise exception 'Aufgaben können nur Eltern dieser Familie zugewiesen werden.';
        end if;

        insert into public.tasks
            (id, family_id, title, due_date, assigned_to, child_id, is_done, recurrence, created_by, revision, updated_at)
        values
            (p_id, p_family_id, p_record->>'title',
             nullif(p_record->>'due_date', '')::date,
             v_assigned_to,
             nullif(p_record->>'child_id', '')::uuid,
             coalesce((p_record->>'is_done')::boolean, false),
             coalesce(p_record->>'recurrence', 'none'),
             auth.uid(), 1, now())
        on conflict (id) do update set
            title = excluded.title, due_date = excluded.due_date,
            assigned_to = excluded.assigned_to, child_id = excluded.child_id,
            is_done = excluded.is_done, recurrence = excluded.recurrence,
            revision = public.tasks.revision + 1, updated_at = now()
        where public.tasks.family_id = p_family_id
          and public.tasks.deleted_at is null
          and public.tasks.revision = p_expected_revision
        returning revision into v_revision;
    elsif p_table = 'events' then
        insert into public.events
            (id, family_id, title, event_date, note, child_id, recurrence, created_by, revision, updated_at)
        values
            (p_id, p_family_id, p_record->>'title',
             nullif(p_record->>'event_date', '')::date,
             coalesce(p_record->>'note', ''),
             nullif(p_record->>'child_id', '')::uuid,
             coalesce(p_record->>'recurrence', 'none'),
             auth.uid(), 1, now())
        on conflict (id) do update set
            title = excluded.title, event_date = excluded.event_date,
            note = excluded.note, child_id = excluded.child_id,
            recurrence = excluded.recurrence,
            revision = public.events.revision + 1, updated_at = now()
        where public.events.family_id = p_family_id
          and public.events.deleted_at is null
          and public.events.revision = p_expected_revision
        returning revision into v_revision;
    else
        insert into public.documents
            (id, family_id, title, extracted_text, child_id, created_by, revision, updated_at)
        values
            (p_id, p_family_id, p_record->>'title',
             coalesce(p_record->>'extracted_text', ''),
             nullif(p_record->>'child_id', '')::uuid,
             auth.uid(), 1, now())
        on conflict (id) do update set
            title = excluded.title, extracted_text = excluded.extracted_text,
            child_id = excluded.child_id,
            revision = public.documents.revision + 1, updated_at = now()
        where public.documents.family_id = p_family_id
          and public.documents.deleted_at is null
          and public.documents.revision = p_expected_revision
        returning revision into v_revision;
    end if;

    if v_revision is not null then
        return jsonb_build_object('status', 'saved', 'revision', v_revision);
    end if;
    if p_table = 'tasks' then
        select revision into v_revision from public.tasks
        where id = p_id and family_id = p_family_id and deleted_at is null;
    elsif p_table = 'events' then
        select revision into v_revision from public.events
        where id = p_id and family_id = p_family_id and deleted_at is null;
    else
        select revision into v_revision from public.documents
        where id = p_id and family_id = p_family_id and deleted_at is null;
    end if;
    return jsonb_build_object('status', 'conflict', 'revision', v_revision);
end;
$$;

revoke all on function public.save_family_record(text, uuid, uuid, integer, jsonb) from public;
grant execute on function public.save_family_record(text, uuid, uuid, integer, jsonb) to authenticated;


create or replace function public.soft_delete_family_record(
    p_table text,
    p_id uuid,
    p_family_id uuid
)
returns void
language plpgsql
security definer
set search_path = public, auth
as $$
begin
    if auth.uid() is null then raise exception 'Bitte zuerst anmelden.'; end if;
    if p_table not in ('tasks', 'events', 'documents') then
        raise exception 'Unsupported family record table';
    end if;

    perform 1 from public.families where id = p_family_id for update;
    if not found then raise exception 'Familie nicht gefunden.'; end if;

    if not exists (
        select 1 from public.family_members
        where family_id = p_family_id and user_id = auth.uid()
    ) then
        raise exception 'Not a member of this family';
    end if;

    execute format(
        'update public.%I set deleted_at = now() where id = $1 and family_id = $2 and deleted_at is null',
        p_table
    ) using p_id, p_family_id;
end;
$$;

revoke all on function public.soft_delete_family_record(text, uuid, uuid) from public;
grant execute on function public.soft_delete_family_record(text, uuid, uuid) to authenticated;

-- KinderKomPass: recheck family membership after acquiring the family lock
-- before creating child profiles or replacement invitations.

create or replace function public.create_family_child(
  p_first_name text,
  p_school_or_daycare text default ''
)
returns uuid
language plpgsql
security definer
set search_path = public, auth
as $$
declare
  current_family uuid;
  new_child_id uuid;
begin
  if auth.uid() is null then
    raise exception 'Bitte zuerst anmelden.';
  end if;

  select family_id into current_family
  from public.family_members
  where user_id = auth.uid()
  limit 1;

  if current_family is null then
    raise exception 'Du bist noch mit keiner Familie verbunden.';
  end if;
  if nullif(trim(p_first_name), '') is null then
    raise exception 'Bitte einen Vornamen eingeben.';
  end if;

  perform 1 from public.families where id = current_family for update;
  if not found then
    raise exception 'Familie nicht gefunden.';
  end if;

  if not exists (
    select 1 from public.family_members
    where family_id = current_family and user_id = auth.uid()
  ) then
    raise exception 'Du bist nicht mehr mit dieser Familie verbunden.';
  end if;

  if exists (
    select 1 from public.children c
    where c.family_id = current_family and c.archived_at is null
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

create or replace function public.create_family_invite()
returns table(invite_code text, expires_at timestamptz)
language plpgsql
security definer
set search_path = public, extensions, auth
as $$
declare
  current_family uuid;
  member_count integer;
  new_code text;
  new_expiry timestamptz := now() + interval '7 days';
begin
  if auth.uid() is null then
    raise exception 'Bitte zuerst anmelden.';
  end if;

  select family_id into current_family
  from public.family_members
  where user_id = auth.uid()
  limit 1;

  if current_family is null then
    raise exception 'Du bist noch mit keiner Familie verbunden.';
  end if;

  perform 1 from public.families where id = current_family for update;
  if not found then
    raise exception 'Familie nicht gefunden.';
  end if;

  if not exists (
    select 1 from public.family_members
    where family_id = current_family and user_id = auth.uid()
  ) then
    raise exception 'Du bist nicht mehr mit dieser Familie verbunden.';
  end if;

  select count(*) into member_count
  from public.family_members where family_id = current_family;

  if member_count >= 2 then
    raise exception 'Diese Familie hat bereits zwei Elternkonten.';
  end if;

  update public.family_invites set used_at = now()
  where family_id = current_family and used_at is null;

  new_code := upper(substr(encode(gen_random_bytes(8), 'hex'), 1, 10));
  insert into public.family_invites(family_id, code_hash, created_by, expires_at)
  values (current_family, encode(digest(new_code, 'sha256'), 'hex'), auth.uid(), new_expiry);

  return query select new_code, new_expiry;
end;
$$;
revoke all on function public.create_family_invite() from public;
grant execute on function public.create_family_invite() to authenticated;

-- KinderKomPass: serialize family creation and invite joining per account.
-- Lock the auth user row before checking membership so two concurrent requests
-- cannot race into separate families or attempt multiple joins.

create or replace function public.create_family_with_invite(p_name text default 'Meine Familie')
returns table(family_id uuid, invite_code text)
language plpgsql
security definer
set search_path = public, extensions, auth
as $$
declare
  new_family_id uuid;
  new_code text;
begin
  if auth.uid() is null then
    raise exception 'Bitte zuerst anmelden.';
  end if;

  perform 1 from auth.users where id = auth.uid() for update;
  if not found then
    raise exception 'Benutzerkonto nicht gefunden.';
  end if;

  if exists (
    select 1 from public.family_members
    where user_id = auth.uid()
  ) then
    raise exception 'Du bist bereits mit einer Familie verbunden.';
  end if;

  insert into public.families(name, created_by)
  values (coalesce(nullif(trim(p_name), ''), 'Meine Familie'), auth.uid())
  returning id into new_family_id;

  insert into public.family_members(family_id, user_id)
  values (new_family_id, auth.uid());

  new_code := upper(substr(encode(gen_random_bytes(8), 'hex'), 1, 10));

  insert into public.family_invites(family_id, code_hash, created_by)
  values (
    new_family_id,
    encode(digest(new_code, 'sha256'), 'hex'),
    auth.uid()
  );

  return query select new_family_id, new_code;
end;
$$;

create or replace function public.join_family_with_invite(p_code text)
returns uuid
language plpgsql
security definer
set search_path = public, extensions, auth
as $$
declare
  invite_row public.family_invites%rowtype;
  target_family uuid;
  member_count integer;
  code_digest text;
begin
  if auth.uid() is null then
    raise exception 'Bitte zuerst anmelden.';
  end if;

  perform 1 from auth.users where id = auth.uid() for update;
  if not found then
    raise exception 'Benutzerkonto nicht gefunden.';
  end if;

  if exists (
    select 1 from public.family_members
    where user_id = auth.uid()
  ) then
    raise exception 'Dein Konto ist bereits mit einer Familie verbunden.';
  end if;

  code_digest := encode(digest(upper(trim(p_code)), 'sha256'), 'hex');

  select family_id into target_family
  from public.family_invites
  where code_hash = code_digest
    and used_at is null
    and expires_at > now();

  if target_family is null then
    raise exception 'Einladungscode ungültig oder abgelaufen.';
  end if;

  perform 1 from public.families
  where id = target_family for update;

  if not found then
    raise exception 'Familie nicht gefunden.';
  end if;

  select * into invite_row
  from public.family_invites
  where family_id = target_family
    and code_hash = code_digest
    and used_at is null
    and expires_at > now()
  for update;

  if not found then
    raise exception 'Einladungscode ungültig oder abgelaufen.';
  end if;

  select count(*) into member_count
  from public.family_members
  where family_id = target_family;

  if member_count >= 2 then
    raise exception 'Diese Familie hat bereits zwei Elternkonten.';
  end if;

  insert into public.family_members(family_id, user_id)
  values (target_family, auth.uid());

  update public.family_invites
  set used_at = now()
  where id = invite_row.id;

  return target_family;
end;
$$;

revoke all on function public.create_family_with_invite(text) from public;
revoke all on function public.join_family_with_invite(text) from public;
grant execute on function public.create_family_with_invite(text) to authenticated;
grant execute on function public.join_family_with_invite(text) to authenticated;

-- Invitation records are managed only through security-definer RPCs.
revoke all on table public.family_invites from public;
revoke all on table public.family_invites from anon;
revoke all on table public.family_invites from authenticated;


-- KinderKomPass: canonical schema write-access hardening.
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


-- KinderKomPass: canonical schema input validation.
create or replace function public.validate_family_input()
returns trigger
language plpgsql
set search_path = public
as $$
begin
  if tg_table_name = 'families' then
    if nullif(trim(new.name), '') is null then raise exception 'Bitte einen Familiennamen eingeben.'; end if;
    if char_length(new.name) > 100 then raise exception 'Der Familienname darf höchstens 100 Zeichen enthalten.'; end if;
  elsif tg_table_name = 'children' then
    if nullif(trim(new.first_name), '') is null then raise exception 'Bitte einen Vornamen eingeben.'; end if;
    if char_length(new.first_name) > 80 then raise exception 'Der Vorname darf höchstens 80 Zeichen enthalten.'; end if;
    if char_length(coalesce(new.school_or_daycare, '')) > 200 then raise exception 'Kita oder Schule darf höchstens 200 Zeichen enthalten.'; end if;
  elsif tg_table_name = 'tasks' then
    if nullif(trim(new.title), '') is null then raise exception 'Der Aufgabentitel darf nicht leer sein.'; end if;
    if char_length(new.title) > 200 then raise exception 'Der Aufgabentitel darf höchstens 200 Zeichen enthalten.'; end if;
    if new.recurrence is null or new.recurrence not in ('none', 'weekly', 'monthly', 'yearly') then raise exception 'Ungültige Aufgaben-Wiederholung.'; end if;
  elsif tg_table_name = 'events' then
    if nullif(trim(new.title), '') is null then raise exception 'Der Termintitel darf nicht leer sein.'; end if;
    if char_length(new.title) > 200 then raise exception 'Der Termintitel darf höchstens 200 Zeichen enthalten.'; end if;
    if char_length(coalesce(new.note, '')) > 10000 then raise exception 'Die Zusatzinfo darf höchstens 10.000 Zeichen enthalten.'; end if;
    if new.recurrence is null or new.recurrence not in ('none', 'weekly', 'monthly', 'yearly') then raise exception 'Ungültige Termin-Wiederholung.'; end if;
  elsif tg_table_name = 'documents' then
    if nullif(trim(new.title), '') is null then raise exception 'Der Dokumenttitel darf nicht leer sein.'; end if;
    if char_length(new.title) > 200 then raise exception 'Der Dokumenttitel darf höchstens 200 Zeichen enthalten.'; end if;
    if char_length(coalesce(new.extracted_text, '')) > 250000 then raise exception 'Der erkannte Dokumenttext ist zu lang (maximal 250.000 Zeichen).'; end if;
  end if;
  return new;
end;
$$;

revoke all on function public.validate_family_input() from public, anon, authenticated;

drop trigger if exists validate_family_input on public.families;
create trigger validate_family_input before insert or update on public.families
for each row execute function public.validate_family_input();

drop trigger if exists validate_family_input on public.children;
create trigger validate_family_input before insert or update on public.children
for each row execute function public.validate_family_input();

drop trigger if exists validate_family_input on public.tasks;
create trigger validate_family_input before insert or update on public.tasks
for each row execute function public.validate_family_input();

drop trigger if exists validate_family_input on public.events;
create trigger validate_family_input before insert or update on public.events
for each row execute function public.validate_family_input();

drop trigger if exists validate_family_input on public.documents;
create trigger validate_family_input before insert or update on public.documents
for each row execute function public.validate_family_input();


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
