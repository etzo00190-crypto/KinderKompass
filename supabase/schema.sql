-- Kinderkompass shared-family data model for Supabase
-- Run this script in Supabase SQL Editor after creating a project.

create extension if not exists pgcrypto;

create table if not exists public.families (
  id uuid primary key default gen_random_uuid(),
  name text not null default 'Meine Familie',
  created_by uuid not null references auth.users(id) on delete cascade,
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
  created_at timestamptz not null default now()
);

create table if not exists public.tasks (
  id uuid primary key default gen_random_uuid(),
  family_id uuid not null references public.families(id) on delete cascade,
  title text not null,
  due_date date,
  assigned_to uuid references auth.users(id) on delete set null,
  is_done boolean not null default false,
  created_by uuid not null references auth.users(id) on delete cascade,
  created_at timestamptz not null default now()
);

create table if not exists public.events (
  id uuid primary key default gen_random_uuid(),
  family_id uuid not null references public.families(id) on delete cascade,
  title text not null,
  event_date date,
  note text not null default '',
  created_by uuid not null references auth.users(id) on delete cascade,
  created_at timestamptz not null default now()
);

create table if not exists public.documents (
  id uuid primary key default gen_random_uuid(),
  family_id uuid not null references public.families(id) on delete cascade,
  title text not null,
  extracted_text text not null default '',
  storage_path text,
  created_by uuid not null references auth.users(id) on delete cascade,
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
create policy "members manage children" on public.children
for all to authenticated using (public.is_family_member(family_id))
with check (public.is_family_member(family_id));

drop policy if exists "members manage tasks" on public.tasks;
create policy "members manage tasks" on public.tasks
for all to authenticated using (public.is_family_member(family_id))
with check (public.is_family_member(family_id) and created_by = auth.uid());

drop policy if exists "members manage events" on public.events;
create policy "members manage events" on public.events
for all to authenticated using (public.is_family_member(family_id))
with check (public.is_family_member(family_id) and created_by = auth.uid());

drop policy if exists "members manage documents" on public.documents;
create policy "members manage documents" on public.documents
for all to authenticated using (public.is_family_member(family_id))
with check (public.is_family_member(family_id) and created_by = auth.uid());
