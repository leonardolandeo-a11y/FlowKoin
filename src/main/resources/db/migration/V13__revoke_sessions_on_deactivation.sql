-- ==========================================
-- FLOWKOIN
-- V13: Deactivation revokes sessions
-- PostgreSQL 17
-- ==========================================

SET LOCAL lock_timeout = '5s';

-- A trigger, because deactivation may be done with plain SQL. The row version
-- rises as well, so an update holding the older row fails instead of
-- reactivating the user.
CREATE FUNCTION revoke_sessions_on_deactivation() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    NEW.credential_version := OLD.credential_version + 1;
    NEW.version := OLD.version + 1;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_users_revoke_sessions_on_deactivation
    BEFORE UPDATE OF active ON users
    FOR EACH ROW
    WHEN (OLD.active AND NOT NEW.active)
    EXECUTE FUNCTION revoke_sessions_on_deactivation();

-- Users deactivated before the trigger existed.
UPDATE users
SET credential_version = credential_version + 1,
    version = version + 1
WHERE NOT active;
