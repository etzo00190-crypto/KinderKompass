-- Monthly family-wide usage limits for documents and OCR.
-- Limits: Basis 10/5, Standard 50/25, Pro 150/75, Premium unlimited.

create table if not exists public.family_usage_monthly (
    family_id uuid not null references public.families(id) on delete cascade,
    period_start date not null,
    documents_count integer not null default 0 check (documents_count >= 0),
    ocr_count integer not null default 0 check (ocr_count >= 0),
    updated_at timestamptz not null default now(),
    primary key (family_id, period_start)
);

alter table public.family_usage_monthly enable row level security;
revoke all on public.family_usage_monthly from anon, authenticated;
grant select on public.family_usage_monthly to authenticated;

drop policy if exists "Family members can read own monthly usage" on public.family_usage_monthly;
create policy "Family members can read own monthly usage"
on public.family_usage_monthly for select to authenticated
using (public.is_family_member(family_id));

create or replace function public.consume_family_ocr_quota(p_family_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = public, auth
as $$
declare
    v_period date := date_trunc('month', timezone('utc', now()))::date;
    v_plan text := 'basis';
    v_limit integer;
    v_used integer;
begin
    if auth.uid() is null then raise exception 'Bitte zuerst anmelden.'; end if;
    perform 1 from public.families where id = p_family_id for update;
    if not found then raise exception 'Familie nicht gefunden.'; end if;
    if not exists (
        select 1 from public.family_members
        where family_id = p_family_id and user_id = auth.uid()
    ) then raise exception 'Not a member of this family'; end if;

    select plan_key into v_plan
    from public.family_subscriptions
    where family_id = p_family_id
      and status in ('active', 'grace_period', 'canceled')
      and (expires_at is null or expires_at > now())
    limit 1;
    v_plan := coalesce(v_plan, 'basis');
    v_limit := case v_plan
        when 'basis' then 5
        when 'standard' then 25
        when 'pro' then 75
        when 'premium' then null
        else 5
    end;

    insert into public.family_usage_monthly (family_id, period_start)
    values (p_family_id, v_period)
    on conflict (family_id, period_start) do nothing;

    select ocr_count into v_used
    from public.family_usage_monthly
    where family_id = p_family_id and period_start = v_period
    for update;

    if v_limit is not null and v_used >= v_limit then
        raise exception 'LIMIT_REACHED:Das monatliche Kontingent für Texterkennungen ist ausgeschöpft.';
    end if;

    update public.family_usage_monthly
    set ocr_count = ocr_count + 1, updated_at = now()
    where family_id = p_family_id and period_start = v_period;

    return jsonb_build_object(
        'plan', v_plan, 'ocr_used', v_used + 1, 'ocr_limit', v_limit,
        'documents_used', (select documents_count from public.family_usage_monthly where family_id = p_family_id and period_start = v_period),
        'period_start', v_period
    );
end;
$$;

revoke all on function public.consume_family_ocr_quota(uuid) from public, anon;
grant execute on function public.consume_family_ocr_quota(uuid) to authenticated;

create or replace function public.check_family_document_quota_before_insert()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
declare
    v_period date := date_trunc('month', timezone('utc', now()))::date;
    v_plan text := 'basis';
    v_limit integer;
    v_used integer;
begin
    -- The family lock serializes document inserts with quota reservations.
    perform 1 from public.families where id = new.family_id for update;

    -- An upsert of an existing document is an edit, not a new document.
    if exists (
        select 1 from public.documents
        where id = new.id and family_id = new.family_id
    ) then
        return new;
    end if;

    select plan_key into v_plan
    from public.family_subscriptions
    where family_id = new.family_id
      and status in ('active', 'grace_period', 'canceled')
      and (expires_at is null or expires_at > now())
    limit 1;
    v_plan := coalesce(v_plan, 'basis');
    v_limit := case v_plan
        when 'basis' then 10
        when 'standard' then 50
        when 'pro' then 150
        when 'premium' then null
        else 10
    end;

    insert into public.family_usage_monthly (family_id, period_start)
    values (new.family_id, v_period)
    on conflict (family_id, period_start) do nothing;

    select documents_count into v_used
    from public.family_usage_monthly
    where family_id = new.family_id and period_start = v_period
    for update;

    if v_limit is not null and v_used >= v_limit then
        raise exception 'LIMIT_REACHED:Das monatliche Dokumentenkontingent ist ausgeschöpft.';
    end if;
    return new;
end;
$$;

create or replace function public.increment_family_document_usage_after_insert()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
declare
    v_period date := date_trunc('month', timezone('utc', now()))::date;
begin
    insert into public.family_usage_monthly (family_id, period_start, documents_count)
    values (new.family_id, v_period, 1)
    on conflict (family_id, period_start)
    do update set documents_count = public.family_usage_monthly.documents_count + 1,
                  updated_at = now();
    return new;
end;
$$;

drop trigger if exists documents_monthly_quota_check on public.documents;
create trigger documents_monthly_quota_check
before insert on public.documents
for each row execute function public.check_family_document_quota_before_insert();

drop trigger if exists documents_monthly_usage_increment on public.documents;
create trigger documents_monthly_usage_increment
after insert on public.documents
for each row execute function public.increment_family_document_usage_after_insert();
