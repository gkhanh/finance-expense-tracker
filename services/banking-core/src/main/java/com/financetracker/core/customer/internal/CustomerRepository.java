package com.financetracker.core.customer.internal;

import com.financetracker.core.customer.Customer;
import com.financetracker.core.shared.web.Db;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class CustomerRepository {

    private final JdbcClient jdbc;

    public CustomerRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** @return false if the customer already existed (a replayed event) */
    public boolean insertIfAbsent(UUID userId, String username, Instant registeredAt, Instant now) {
        return jdbc.sql("""
                        INSERT INTO customers (user_id, username, registered_at, created_at)
                        VALUES (:id, :username, :registeredAt, :now)
                        ON CONFLICT (user_id) DO NOTHING
                        """)
                .param("id", userId)
                .param("username", username)
                .param("registeredAt", Db.ts(registeredAt))
                .param("now", Db.ts(now))
                .update() == 1;
    }

    /** Nothing to do for a user this service never knew. */
    void rename(UUID userId, String username) {
        jdbc.sql("UPDATE customers SET username = :username WHERE user_id = :id")
                .param("username", username)
                .param("id", userId)
                .update();
    }

    public Optional<Customer> findById(UUID userId) {
        return jdbc.sql("SELECT user_id, username FROM customers WHERE user_id = :id")
                .param("id", userId)
                .query((rs, n) -> new Customer(rs.getObject("user_id", UUID.class), rs.getString("username")))
                .optional();
    }

    public Optional<Customer> findByUsername(String username) {
        return jdbc.sql("SELECT user_id, username FROM customers WHERE lower(username) = lower(:username)")
                .param("username", username)
                .query((rs, n) -> new Customer(rs.getObject("user_id", UUID.class), rs.getString("username")))
                .optional();
    }

    public Map<UUID, Customer> findByIds(Collection<UUID> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        return jdbc.sql("SELECT user_id, username FROM customers WHERE user_id IN (:ids)")
                .param("ids", userIds)
                .query((rs, n) -> new Customer(rs.getObject("user_id", UUID.class), rs.getString("username")))
                .list().stream()
                .collect(Collectors.toMap(Customer::userId, Function.identity()));
    }
}
