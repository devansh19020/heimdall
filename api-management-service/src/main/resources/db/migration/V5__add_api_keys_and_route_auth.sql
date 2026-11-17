-- Route-level authorization: a route is either open (NONE) or needs a tenant API key,
-- optionally carrying specific scopes. Existing routes stay open.
ALTER TABLE api_routes
    ADD COLUMN auth_mode VARCHAR(20) NOT NULL DEFAULT 'NONE';

CREATE TABLE route_required_scopes (
    route_pk BIGINT NOT NULL,
    scope VARCHAR(64) NOT NULL,
    CONSTRAINT pk_route_required_scopes PRIMARY KEY (route_pk, scope),
    CONSTRAINT fk_route_required_scopes_route FOREIGN KEY (route_pk) REFERENCES api_routes (id) ON DELETE CASCADE
);

-- Tenant API keys. Only a SHA-256 hash of the key is stored; the key itself is shown once.
-- key_prefix is the public, unique part of the key, used to find it and to identify clients.
CREATE TABLE api_keys (
    id BIGINT NOT NULL AUTO_INCREMENT,
    organization_id BIGINT NOT NULL,
    name VARCHAR(100) NOT NULL,
    key_prefix VARCHAR(16) NOT NULL,
    key_hash VARCHAR(64) NOT NULL,
    expires_at DATETIME(6),
    revoked_at DATETIME(6),
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    CONSTRAINT pk_api_keys PRIMARY KEY (id),
    CONSTRAINT uk_api_keys_prefix UNIQUE (key_prefix),
    CONSTRAINT fk_api_keys_organization FOREIGN KEY (organization_id) REFERENCES organizations (id)
);

CREATE TABLE api_key_scopes (
    api_key_id BIGINT NOT NULL,
    scope VARCHAR(64) NOT NULL,
    CONSTRAINT pk_api_key_scopes PRIMARY KEY (api_key_id, scope),
    CONSTRAINT fk_api_key_scopes_key FOREIGN KEY (api_key_id) REFERENCES api_keys (id) ON DELETE CASCADE
);
