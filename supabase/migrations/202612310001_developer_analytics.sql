-- KinderKomPass: privacy-conscious developer analytics.
-- Only the explicitly approved operator can read aggregate reports.
-- Authenticated users may submit the small allow-listed usage events.

create table if not exists public.app_analytics_events (
    id bigint generated always as identity primary key,
    user_id uuid not null references auth.users(id) on delete cascade,
    installation_id uuid not null,
    event_type text not null check (event_type in ('app_install', 'app_open')),
    created_at timestamptz not null default now()
);

create index if not exists app_analytics_events_created_at_idx
    on public.app_analytics_events (created_at desc);
create index if not exists app_analytics_events_user_created_idx
    on public.app_analytics_events (user_id, created_at desc);

create table if not exists public.app_feature_usage_events (
    id bigint generated always as identity primary key,
    user_id uuid not null references auth.users(id) on delete cascade,
    installation_id uuid not null,
    event_type text not null check (event_type in ('document_added', 'task_created', 'calendar_event_created')),
    created_at timestamptz not null default now()
);

create index if not exists app_feature_usage_events_created_at_idx
    on public.app_feature_usage_events (created_at desc);

alter table public.app_analytics_events enable row level security;
alter table public.app_feature_usage_events enable row level security;

revoke all on public.app_analytics_events from anon, authenticated;
revoke all on public.app_feature_usage_events from anon, authenticated;

create or replace function public.record_app_analytics_event(
    p_event_type text,
    p_installation_id uuid
) returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_user_id uuid := auth.uid();
begin
    if v_user_id is null then
        raise exception 'Authentication required' using errcode = '28000';
    end if;
    if p_event_type not in ('app_install', 'app_open') or p_installation_id is null then
        raise exception 'Invalid analytics event' using errcode = '22023';
    end if;

    insert into public.app_analytics_events (user_id, installation_id, event_type)
    values (v_user_id, p_installation_id, p_event_type);
end;
$$;

create or replace function public.record_app_feature_usage_event(
    p_event_type text,
    p_installation_id uuid
) returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_user_id uuid := auth.uid();
begin
    if v_user_id is null then
        raise exception 'Authentication required' using errcode = '28000';
    end if;
    if p_event_type not in ('document_added', 'task_created', 'calendar_event_created')
       or p_installation_id is null then
        raise exception 'Invalid feature event' using errcode = '22023';
    end if;

    insert into public.app_feature_usage_events (user_id, installation_id, event_type)
    values (v_user_id, p_installation_id, p_event_type);
end;
$$;

create or replace function public.get_app_analytics_summary()
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_email text;
    v_result jsonb;
begin
    select lower(u.email) into v_email
    from auth.users u
    where u.id = auth.uid();

    if v_email is distinct from 'dennis.841@outlook.de' then
        raise exception 'Developer analytics access denied' using errcode = '42501';
    end if;

    select jsonb_build_object(
        'installations_total',
        (select count(distinct installation_id)
         from public.app_analytics_events where event_type = 'app_install'),
        'dau_today',
        (select count(distinct user_id)
         from public.app_analytics_events
         where event_type = 'app_open'
           and created_at >= date_trunc('day', now() at time zone 'UTC') at time zone 'UTC'),
        'mau_current_month',
        (select count(distinct user_id)
         from public.app_analytics_events
         where event_type = 'app_open'
           and created_at >= date_trunc('month', now() at time zone 'UTC') at time zone 'UTC'),
        'app_opens_total',
        (select count(*) from public.app_analytics_events where event_type = 'app_open'),
        'daily',
        coalesce((
            select jsonb_agg(jsonb_build_object(
                'date', d.day::text,
                'active_users', d.active_users,
                'app_opens', d.app_opens
            ) order by d.day)
            from (
                select (created_at at time zone 'UTC')::date as day,
                       count(distinct user_id) as active_users,
                       count(*) as app_opens
                from public.app_analytics_events
                where event_type = 'app_open'
                  and created_at >= now() - interval '30 days'
                group by 1
            ) d
        ), '[]'::jsonb),
        'monthly',
        coalesce((
            select jsonb_agg(jsonb_build_object(
                'month', m.month::text,
                'active_users', m.active_users,
                'app_opens', m.app_opens
            ) order by m.month)
            from (
                select date_trunc('month', created_at at time zone 'UTC')::date as month,
                       count(distinct user_id) as active_users,
                       count(*) as app_opens
                from public.app_analytics_events
                where event_type = 'app_open'
                  and created_at >= (date_trunc('month', now() at time zone 'UTC') - interval '11 months') at time zone 'UTC'
                group by 1
            ) m
        ), '[]'::jsonb)
    ) into v_result;

    return v_result;
end;
$$;

create or replace function public.get_app_feature_usage_summary()
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_email text;
    v_result jsonb;
begin
    select lower(u.email) into v_email
    from auth.users u
    where u.id = auth.uid();

    if v_email is distinct from 'dennis.841@outlook.de' then
        raise exception 'Developer analytics access denied' using errcode = '42501';
    end if;

    select jsonb_build_object(
        'totals', jsonb_build_object(
            'documents', (select count(*) from public.app_feature_usage_events where event_type = 'document_added'),
            'tasks', (select count(*) from public.app_feature_usage_events where event_type = 'task_created'),
            'calendar_events', (select count(*) from public.app_feature_usage_events where event_type = 'calendar_event_created')
        ),
        'daily',
        coalesce((
            select jsonb_agg(jsonb_build_object(
                'day', d.day::text,
                'documents', d.documents,
                'tasks', d.tasks,
                'calendar_events', d.calendar_events
            ) order by d.day)
            from (
                select (created_at at time zone 'UTC')::date as day,
                       count(*) filter (where event_type = 'document_added') as documents,
                       count(*) filter (where event_type = 'task_created') as tasks,
                       count(*) filter (where event_type = 'calendar_event_created') as calendar_events
                from public.app_feature_usage_events
                where created_at >= now() - interval '30 days'
                group by 1
            ) d
        ), '[]'::jsonb),
        'monthly',
        coalesce((
            select jsonb_agg(jsonb_build_object(
                'month', m.month::text,
                'documents', m.documents,
                'tasks', m.tasks,
                'calendar_events', m.calendar_events
            ) order by m.month)
            from (
                select date_trunc('month', created_at at time zone 'UTC')::date as month,
                       count(*) filter (where event_type = 'document_added') as documents,
                       count(*) filter (where event_type = 'task_created') as tasks,
                       count(*) filter (where event_type = 'calendar_event_created') as calendar_events
                from public.app_feature_usage_events
                where created_at >= date_trunc('month', now() at time zone 'UTC') - interval '11 months'
                group by 1
            ) m
        ), '[]'::jsonb)
    ) into v_result;

    return v_result;
end;
$$;

revoke all on function public.record_app_analytics_event(text, uuid) from public, anon;
revoke all on function public.record_app_feature_usage_event(text, uuid) from public, anon;
revoke all on function public.get_app_analytics_summary() from public, anon;
revoke all on function public.get_app_feature_usage_summary() from public, anon;

grant execute on function public.record_app_analytics_event(text, uuid) to authenticated;
grant execute on function public.record_app_feature_usage_event(text, uuid) to authenticated;
grant execute on function public.get_app_analytics_summary() to authenticated;
grant execute on function public.get_app_feature_usage_summary() to authenticated;
