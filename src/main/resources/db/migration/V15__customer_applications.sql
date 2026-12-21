-- Controlled banking onboarding applications (Modelo A).
-- One non-rejected application per external identity (issuer + subject); rejected applications are
-- preserved as history and a new submission is allowed afterwards. The resulting customer_id is
-- set only on approval, together with the identity link, in the approval transaction.
CREATE TABLE customer_applications (
  id UUID PRIMARY KEY,
  issuer VARCHAR(512) NOT NULL,
  subject VARCHAR(255) NOT NULL,
  display_name VARCHAR(128),
  state VARCHAR(16) NOT NULL,
  requested_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  verified_by_issuer VARCHAR(512),
  verified_by_subject VARCHAR(255),
  verification_method VARCHAR(32),
  verified_at TIMESTAMPTZ,
  reviewed_by_issuer VARCHAR(512),
  reviewed_by_subject VARCHAR(255),
  reviewed_at TIMESTAMPTZ,
  decision_reason_code VARCHAR(64),
  customer_id VARCHAR(64),
  CONSTRAINT ck_customer_application_state
    CHECK (state IN ('SUBMITTED', 'VERIFIED', 'APPROVED', 'REJECTED')),
  CONSTRAINT ck_customer_application_method
    CHECK (verification_method IS NULL OR verification_method IN ('IN_PERSON', 'DOCUMENT', 'EXTERNAL_ATTESTATION')),
  CONSTRAINT ck_customer_application_reason
    CHECK (decision_reason_code IS NULL OR decision_reason_code IN ('INSUFFICIENT_INFORMATION', 'IDENTITY_UNVERIFIED', 'POLICY_DECLINED', 'OTHER')),
  CONSTRAINT ck_customer_application_customer
    CHECK (state <> 'APPROVED' OR customer_id IS NOT NULL)
);

CREATE UNIQUE INDEX uq_customer_application_active_identity
  ON customer_applications (issuer, subject)
  WHERE state <> 'REJECTED';

CREATE INDEX idx_customer_application_identity
  ON customer_applications (issuer, subject);

CREATE TABLE customer_application_idempotency (
  idempotency_key VARCHAR(128) PRIMARY KEY,
  application_id UUID REFERENCES customer_applications(id),
  request_hash VARCHAR(64) NOT NULL,
  outcome VARCHAR(16) NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
