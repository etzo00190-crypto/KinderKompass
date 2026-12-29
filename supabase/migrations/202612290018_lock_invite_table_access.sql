-- KinderKomPass: invitation hashes and lifecycle are accessible only through security-definer RPCs.
-- Clients must never read, insert, update, or delete invitation rows directly.

revoke all on table public.family_invites from public;
revoke all on table public.family_invites from anon;
revoke all on table public.family_invites from authenticated;
