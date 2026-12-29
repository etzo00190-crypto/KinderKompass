-- KinderKomPass: serialize shared-record writes and soft deletes with family leave.
-- Lock the family row first, then verify membership, matching leave/join operations.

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
