package com.financetracker.core.customer.web;

import com.financetracker.core.customer.Customers;
import com.financetracker.core.shared.web.ApiException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Lets the sender confirm a recipient before sending ("Send to @bob?"). Exact username only,
 * returning only the username: no search, no ids, no emails, so it cannot be used to list
 * customers. Brute-force probing is limited by the edge rate limits (M5).
 */
@RestController
public class CustomerController {

    private final Customers customers;

    public CustomerController(Customers customers) {
        this.customers = customers;
    }

    public record LookupResponse(String username) {}

    @GetMapping("/api/customers/lookup")
    LookupResponse lookup(@RequestParam String username) {
        if (username.isBlank() || username.length() > 64) {
            throw ApiException.badRequest("invalid_username", "Enter a username.");
        }
        return customers.findByUsername(username)
                .map(customer -> new LookupResponse(customer.username()))
                .orElseThrow(() -> ApiException.notFound("recipient_not_found", "No customer with this username."));
    }
}
