-- Identity links and internally managed banking roles (OIDC resource server edge).
-- One external identity (issuer + subject) maps to at most one internal customer per issuer, and
-- at most one external identity per issuer may map to a given customer. customer_id stays a
-- logical reference (no physical FK), consistent with accounts.holder_customer_id.
CREATE TABLE identity_links (
  id UUID PRIMARY KEY,
  issuer VARCHAR(512) NOT NULL,
  subject VARCHAR(255) NOT NULL,
  customer_id VARCHAR(64) NOT NULL,
  CONSTRAINT uq_identity_link_issuer_subject UNIQUE (issuer, subject),
  CONSTRAINT uq_identity_link_issuer_customer UNIQUE (issuer, customer_id)
);

CREATE TABLE identity_roles (
  id UUID PRIMARY KEY,
  issuer VARCHAR(512) NOT NULL,
  subject VARCHAR(255) NOT NULL,
  role VARCHAR(64) NOT NULL,
  CONSTRAINT uq_identity_role UNIQUE (issuer, subject, role)
);
