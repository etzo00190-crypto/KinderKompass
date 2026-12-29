-- KinderKomPass: synchronized soft deletes for family records
-- Run once in the Supabase SQL Editor.

alter table public.tasks
    add column if not exists deleted_at timestamptz;

alter table public.events
    add column if not exists deleted_at timestamptz;

alter table public.documents
    add column if not exists deleted_at timestamptz;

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
    if p_table not in ('tasks', 'events', 'documents') then
        raise exception 'Unsupported family record table';
    end if;

    if not exists (
        select 1 from public.family_members
        where family_id = p_family_id and user_id = auth.uid()
    ) then
        raise exception 'Not a member of this family';
    end if;

    execute format(
        'update public.%I set deleted_at = now() where id = $1 and family_id = $2 and deleted_at is null',
        p_table
    )
    using p_id, p_family_id;
end;
$$;

revoke all on function public.soft_delete_family_record(text, uuid, uuid) from public;
grant execute on function public.soft_delete_family_record(text, uuid, uuid) to authenticated;
