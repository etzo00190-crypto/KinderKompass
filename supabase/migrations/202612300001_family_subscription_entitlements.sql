-- KinderKomPass: family-level subscription and entitlement source of truth.
-- A family has one subscription shared by both parent accounts.
-- No authenticated client may create or modify subscription state; verified
-- Google Play purchase updates must be written by a trusted server function.

create table if not exists public.family_subscriptions (
  family_id uuid primary key references public.families(id) on delete cascade,
  plan_key text not null default 'basis'
    check (plan_key in ('basis', 'standard', 'pro', 'premium')),
  status text not null default 'active'
    check (status in ('active', 'grace_period', 'canceled', 'expired', 'pending', 'paused', 'on_hold')),
  billing_provider text
    check (billing_provider is null or billing_provider in ('google_play')),
  product_id text,
  base_plan_id text,
  purchase_token_hash text,
  order_id text,
  started_at timestamptz,
  expires_at timestamptz,
  auto_renewing boolean not null default false,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  constraint family_subscription_paid_provider_check check (
    (plan_key = 'basis' and billing_provider is null and purchase_token_hash is null)
    or
    (plan_key <> 'basis' and billing_provider is not null and purchase_token_hash is not null)
  )
);

create index if not exists family_subscriptions_expiry_idx
  on public.family_subscriptions(expires_at)
  where expires_at is not null;

alter table public.family_subscriptions enable row level security;

drop policy if exists "family members can view subscription" on public.family_subscriptions;
create policy "family members can view subscription"
  on public.family_subscriptions
  for select
  to authenticated
  using (public.is_family_member(family_id));

-- Clients may read their family's subscription but cannot grant themselves
-- a paid plan, alter an expiry date, or replace purchase evidence.
revoke all on table public.family_subscriptions from anon, authenticated;
grant select on table public.family_subscriptions to authenticated;
grant all on table public.family_subscriptions to service_role;

comment on table public.family_subscriptions is
  'One subscription per family. Paid state is written only by trusted server-side purchase verification.';
comment on column public.family_subscriptions.purchase_token_hash is
  'One-way hash of the Google Play purchase token; never store the raw token in this table.';
