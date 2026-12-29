-- Link shared family records to a child without allowing cross-family references.
alter table public.tasks add column if not exists recurrence text not null default 'none' check (recurrence in ('none','weekly','monthly','yearly'));
alter table public.events add column if not exists recurrence text not null default 'none' check (recurrence in ('none','weekly','monthly','yearly'));
alter table public.tasks add column if not exists child_id uuid;
alter table public.events add column if not exists child_id uuid;
alter table public.documents add column if not exists child_id uuid;

do $$
begin
  if not exists (select 1 from pg_constraint where conname = 'children_family_id_id_unique') then
    alter table public.children add constraint children_family_id_id_unique unique (family_id, id);
  end if;
  if not exists (select 1 from pg_constraint where conname = 'tasks_child_same_family_fk') then
    alter table public.tasks add constraint tasks_child_same_family_fk
      foreign key (family_id, child_id) references public.children(family_id, id);
  end if;
  if not exists (select 1 from pg_constraint where conname = 'events_child_same_family_fk') then
    alter table public.events add constraint events_child_same_family_fk
      foreign key (family_id, child_id) references public.children(family_id, id);
  end if;
  if not exists (select 1 from pg_constraint where conname = 'documents_child_same_family_fk') then
    alter table public.documents add constraint documents_child_same_family_fk
      foreign key (family_id, child_id) references public.children(family_id, id);
  end if;
end $$;

create index if not exists tasks_family_child_idx on public.tasks(family_id, child_id);
create index if not exists events_family_child_idx on public.events(family_id, child_id);
create index if not exists documents_family_child_idx on public.documents(family_id, child_id);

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
