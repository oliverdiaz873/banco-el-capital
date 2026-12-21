package com.bancoelcapital.identity;

import java.util.Set;

/**
 * Internal resolution of a verified external identity: the linked banking customer, if any, and the
 * banking roles assigned internally. {@code customerId} is null when no link exists (an
 * authenticated person who is not yet a bank customer, or an employee without a customer link).
 */
public record ResolvedIdentity(String customerId, Set<String> roles) {}
