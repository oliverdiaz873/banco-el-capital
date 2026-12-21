# ADR-01: Modular Monolith and Module Boundaries

## Context
Banco El Capital is a long-term banking engineering project for advanced learning and professional demonstration.

It requires:
- financial integrity;
- consistency;
- concurrency;
- idempotency;
- determinability after failures;
- early auditability and traceability;
- security;
- maintainability;
- testability;
- architectural evolution without introducing premature distributed complexity.

We need an initial architecture with real boundaries and local transactions that can evolve toward distributed systems only when sufficient technical or operational justification exists.

## Decision
Banco El Capital MUST start as a **Modular Monolith** with real architectural boundaries defined by responsibilities, ownership, invariants, and consistency boundaries.

Boundaries MUST NOT exist only as folder organization.

### Domain Modules

#### Identity / Customers
Responsible for:
- Customer;
- conceptual identity;
- Holder identity;
- identity rules under its responsibility.

It does NOT own financial logic.

It does NOT own the Account-Holder ownership relationship.

#### Accounts
Responsible for:
- Account;
- lifecycle / state;
- Account-Holder relationship;
- product reference;
- account operability.

It does NOT own global financial logic.

#### Financial Operations
Responsible for:
- Financial Operations;
- deposits;
- withdrawals;
- transfers as use cases;
- financial invariants;
- idempotency;
- financial consistency coordination.

The initial concentration of these responsibilities is accepted because Financial Operations is the natural owner of financial invariants.

The future God Module risk MUST be documented explicitly (see Notes).

#### Beneficiaries
Responsible for:
- Beneficiaries;
- relationship with Customer;
- references to authorized destinations;
- Account resolution when needed.

It does NOT own Accounts.

### Audit / Trace as cross-cutting capability
Audit / Trace MUST be treated as a cross-cutting capability, not as a fifth domain module.

It MUST:
- provide traceability capability;
- allow other modules to produce evidence through contracts;
- stay out of financial rules.

Not decided yet:
- physical storage;
- data schema;
- technology;
- logging framework.

### Dependency Rules

Allowed:
- Financial Operations -> Accounts
- Financial Operations -> Identity / Customers
- Financial Operations -> Audit / Trace
- Financial Operations -> Beneficiaries.api (transfer-time owner-scoped read-only resolution only, via the public contract, inside the transfer local transaction; no direct state, database, or mutation access)
- Beneficiaries -> Customers
- Beneficiaries -> Accounts for necessary resolution / query

Scope clarification (binding): this edge grants no access to Beneficiaries repositories, internal entities, or tables, and no write or management capability. Financial Operations retains ownership of the local financial transaction; Beneficiaries retains ownership of resolution. Every other Financial Operations -> Beneficiaries edge (internal, web, persistence, write, management) remains prohibited under the unchanged Prohibited rules below.

Prohibited:
- Accounts -> Financial Operations to delegate financial logic;
- any module -> direct access to another module internal state;
- any module -> direct access to another module database;
- any module -> direct modification of state owned by another module;
- any module -> bypassing the owner module contract.

No concrete Java interfaces are created by this ADR.

### Communication
The initial architecture MUST use:
- internal contracts;
- synchronous communication;
- in-process communication.

It MUST NOT introduce:
- HTTP between modules;
- Kafka;
- Redis;
- distributed event bus.

Domain Events may exist as domain concepts, but this does NOT imply distributed infrastructure.

### Transactions / Consistency
The Modular Monolith MAY use:
- local transactions;
- strong consistency when needed;
- coordination within the same process.

It MUST NOT introduce distributed transactions.

Not decided yet:
- isolation levels;
- locking strategy;
- PostgreSQL;
- ORM;
- SQL;
- physical persistence strategy.

### Evolution
Extractability is not obligation to extract.

A future module extraction will require sufficient evidence, for example:
- independent scaling;
- availability isolation;
- ownership;
- deployment independence;
- security boundaries;
- operational requirements;
- substantially different workloads;
- independent evolution;
- mature consistency boundaries.

No decision is made now about when an extraction will happen.

### Physical Representation (Addendum)
The logical modularity defined above also has an explicit physical feature-based representation
(see ADR-17). Boundaries do not rely on packages alone: permitted dependencies are expressed
through module contracts (`api/`), implementations stay encapsulated (`internal/`), and HTTP
boundaries live with their own feature (`web/`). These are encapsulation mechanisms, not a
mandatory template: a package exists only where it adds real encapsulation. ArchUnit verifies
the boundaries at build time.

## Consequences
- What becomes easier or more possible:
  - explicit boundaries;
  - local transactions;
  - lower operational complexity;
  - better testability;
  - progressive evolution;
  - possible future extraction.
- What becomes harder or more difficult:
  - requires architectural discipline;
  - incorrect dependencies can degrade the architecture;
  - Financial Operations may grow too large;
  - boundaries must be actively maintained.
- Trade-offs:
  - discipline cost now versus distributed complexity cost later;
  - concentration of financial invariants in one owner versus premature artificial split.

## Alternatives Considered
- Coupled / Traditional Monolith -> Rejected: high coupling, weak boundaries, harder evolution.
- Modular Monolith -> Selected: clear boundaries, local transactions, lower operational complexity, better testability, progressive evolution, future extraction possibility.
- Microservices from Day One -> Rejected: distributed complexity, additional consistency problems, higher operational load, higher testing complexity, no current justification.

## Status
Accepted — formally approved by human review. This acceptance **incorporates
the Addendum above as an integral part of ADR-01**: original sections are
preserved as the historical record, and where the Addendum declares a
statement superseded or clarified, the Addendum prevails. Acceptance of
ADR-01 does not change the status of any other ADR; ADRs cited in the
Addendum retain their own states.

## Notes
- God Module risk: Financial Operations initially concentrates several invariants as natural owner. Future split signals that could justify separation: excessive responsibilities, independent change cycles, different ownership, different scale needs, excessively coupled tests, clearly separable consistency boundaries. Evolution will require evidence.
- Explicitly out of scope for ADR-01 (remain open): financial model; balance model; stored / derived / hybrid physical representation; double-entry; persistence engine; PostgreSQL; authentication implementation; authorization implementation; REST / API contracts; transfer representation; reversal; audit storage; Kafka; Redis; Kubernetes; cloud; distributed events; microservice extraction; Product details; detailed account lifecycle transitions.
- Future stack context (already decided elsewhere, NOT part of this ADR, NOT installed/configured here): Jest for testing; Playwright for E2E; Tailwind CSS for frontend styling.
- Language: MUST for decided architectural rules; SHOULD for recommendations; MAY for future possibilities.
- Consistency check at creation time: boundaries allow approved Requirements; no contradiction detected with Architecture Discovery or Domain Modeling Discovery; no unnecessary infrastructure introduced; boundaries strong enough to protect financial invariants while allowing future evolution without premature microservices.

## Addendum — Post-implementation clarifications (ADR-17, ADR-18, ADR-21, ADR-23)

This addendum is part of ADR-01. The original text above is preserved as the
historical record of the initial decision. Where this addendum expressly
declares a statement superseded or clarified, this addendum prevails; in
everything else, the original Decision stands unchanged. With the exception
of A6 and A7 — which **incorporate new governance rules proposed by this
addendum** (operative review duties and a reconsideration procedure that
the original text did not contain) — this addendum introduces no new
architectural direction: it records how later Accepted decisions
(ADR-17, ADR-18, ADR-19, ADR-21) and the actual implementation have since
concretized or bounded the statements below, and is binding for
interpretation of ADR-01 from its acceptance onward. References to ADR-23
in this addendum are references to a proposal still pending acceptance;
nothing herein presupposes or depends on that acceptance (see A1).

### A1. Scope of the communication prohibition (clarifies "Communication")

The rule "MUST NOT introduce HTTP between modules" (and Kafka, Redis, or a
distributed event bus) applies to communication **between modules inside the
monolith**, which remains synchronous and in-process. It does not apply to
the boundary between a future client/employee application (`apps/web`,
`apps/admin`) and this backend monolith, should such applications be
created: that boundary would be application-boundary HTTP/REST
communication, not inter-module communication within the monolith. (ADR-23
D6 proposes to govern that boundary; ADR-23 is still Proposed, and this
addendum neither presupposes nor depends on its acceptance.) The prohibition
on distributed infrastructure inside the monolith is unchanged.

### A2. Frontend stack note superseded

The Notes statement that Jest, Playwright, and Tailwind CSS were "already
decided elsewhere" is **superseded and retracted as a decision record**. No
frontend technology is approved by ADR-01, and nothing in that note may be
cited as an existing decision. Frontend technology remains open, to be
decided by its own ADR (see ADR-23, "Decisiones pendientes" 1–2). Those
tools may be considered as candidates there, without any presumption.

### A3. Statements recording open items subsequently decided, implemented, or bounded

The following original statements are superseded as present-tense facts;
they remain accurate only as a record of the state at drafting time. To
avoid any ambiguity, each item distinguishes three different things that
must not be conflated: (i) **facts verified in the current code**,
(ii) **governing ADRs in `Accepted` state**, which are binding decisions,
and (iii) **ADRs still in `Proposed` state**, which are cited only as the
texts that record a direction — they are **not** presented as decisions in
force, and nothing in this table changes their status.

| Original statement | Fact verified in code today | Governing ADR and its status |
|---|---|---|
| Audit physical storage/schema/technology "not decided yet" | Implemented: `audit_event` persistence via Flyway/JPA behind the `audit` contracts (`JpaAuditRecorder`) | ADR-11 (auditability) — **Proposed**; cited as record only, not in force |
| Isolation levels, locking strategy, PostgreSQL, ORM, SQL "not decided yet" | PostgreSQL 16 with JPA/Hibernate and Flyway, `validate` mode; service-owned transfer write transactions pin READ COMMITTED; account legs use UUID-ordered pessimistic locks | Locking/transaction semantics: ADR-18 and ADR-21 — **Accepted**. Persistence strategy/engine: ADR-08 — **Proposed**; the PostgreSQL/JPA choice is verified as implemented fact, not as an Accepted ADR-08 decision |
| "No concrete Java interfaces are created by this ADR" | Superseded: inter-module contracts exist today (`accounts.api`, `beneficiaries.api`, `audit.api`, identity contracts), enforced by ArchUnit | Feature-based packaging and `api`/`internal`/`web` encapsulation: ADR-17 — **Accepted** |
| REST / API contracts (out of scope) | Concretely implemented under `/api/v1` (19 operations, safe errors, correlation, idempotency + hash recovery) | ADR-10 — **Proposed**. ADR-23 D6, expressly independent of ADR-10, is likewise still a proposal; neither is presented here as in force |
| Transfer representation (out of scope) | Implemented as one operation + two linked movements, Option A representation | ADR-18 — **Accepted** |
| Account lifecycle transitions (out of scope) | Implemented: block/unblock/close with zero-balance close | ADR-19 — **Accepted** |
| Financial model; stored/derived/hybrid balance representation (out of scope) | Implemented direction: stored balance with immutable movements | ADR-02 and ADR-15 — **Proposed**; cited as record only. Their acceptance remains a separate decision, not effected by this addendum |
| Authentication / authorization implementation (out of scope) | **Not implemented as real authentication**: the `X-Actor-Id` stub with `StubAuthorizationService` remains in place | ADR-09 — **Proposed**; real authentication remains open (risk A-2) |
| Reversal; Kafka; Redis; Kubernetes; cloud; distributed events; microservice extraction (out of scope) | Not introduced anywhere in code or configuration | No governing Accepted ADR introduces them; they remain prohibited/deferred under A7 below |

### A4. Identity / Customers: conceptual-to-physical mapping

The single conceptual module "Identity / Customers" above is realized
physically by two packages, `identity/` and `customers/`, without any change
to the conceptual responsibilities assigned there. For the avoidance of
doubt, the dependency list is completed with one permitted edge that the
implementation has used since the Customer Foundation:
`customers -> identity` (the `customers` module implements the identity
gateway contract owned by `identity`). The reverse edge
(`identity -> customers`) remains prohibited, as do all other unlisted
edges. Concepts are unchanged: identity rules and the Customer aggregate
live in `customers`; the Account–Holder relationship remains owned by
`accounts`.

### A5. Beneficiaries -> Accounts: narrowed to the public contract

The permitted edge "Beneficiaries -> Accounts for necessary resolution /
query" is clarified, in the same binding sense as the existing
`Financial Operations -> Beneficiaries.api` clarification: it means access
**only** through the public `accounts.api` contract (destination/existence
and currency resolution) — never `accounts` internal or web packages,
entities, repositories, or tables, and never any write capability. This
matches the ArchUnit-enforced boundary as implemented.

### A6. God Module risk: review discipline

**New governance rule proposed by this addendum** (it does not appear in the
original ADR-01 text, which only required the risk to be documented and
listed split signals): the split signals recorded in Notes (excessive
responsibilities, independent change cycles, different ownership,
different scale needs, excessively coupled tests, clearly separable
consistency boundaries) are adopted as the operative review checklist for
Financial Operations, and the risk **shall be reviewed at each phase
closure and whenever any signal appears**; separation, if any, follows the
evidence rule in "Evolution" and requires its own decision. The current
subdivision into `core`, `deposit`, `withdrawal`, `transfer`, and
`history` sub-features is recorded as the first mitigation; ownership of
financial invariants is unchanged.

### A7. Review triggers for infrastructure prohibitions

**New governance rule proposed by this addendum** (the original ADR-01
states the prohibitions and the evolution signals, but establishes no
review procedure): the MUST NOT rules against distributed transactions,
Kafka, Redis, Kubernetes, and microservice extraction remain fully in
force, and no exception is permitted by appeal to future ambition or to
this addendum. Reconsideration requires (a) concrete evidence against the
"Evolution" signals — independent scaling, availability isolation,
ownership, deployment independence, security boundaries, operational
requirements, substantially different workloads, independent evolution,
mature consistency boundaries — and (b) a specific ADR deciding the change,
with the Context above (long-term banking integrity, evolution only on
sufficient justification) as its rationale. Until both exist, the
prohibitions stand without expiry.

### A8. Frontend feature boundaries (extends "Boundaries MUST NOT exist only as folder organization")

That principle will apply equally to future frontend applications organized
by features under ADR-23 D5 — **once ADR-23 is accepted** — and its
enforcement is conditioned on **both** that acceptance and the future
frontend technology ADR defining an automated boundary-verification
mechanism equivalent in purpose to ArchUnit for each app (ADR-23 pending
decision 1). Until both conditions hold, frontend feature boundaries, if
any are sketched, are enforced by review only and must not be represented
as mechanically guaranteed; no frontend app may claim F1/F2-style
encapsulation as verified before then.
