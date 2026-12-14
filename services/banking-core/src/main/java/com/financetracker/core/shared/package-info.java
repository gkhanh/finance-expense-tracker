/**
 * Shared infrastructure used by every module: configuration, security (JWT resource server),
 * error handling, idempotency keys, the transactional outbox and Kafka consumer plumbing.
 *
 * <p>It is an <em>open</em> module: other modules may use its sub-packages directly. It holds no
 * business rules and depends on no other module.
 */
@ApplicationModule(type = ApplicationModule.Type.OPEN, displayName = "Shared infrastructure")
package com.financetracker.core.shared;

import org.springframework.modulith.ApplicationModule;
