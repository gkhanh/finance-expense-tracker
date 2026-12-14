package com.financetracker.core.transfer.web;

import java.time.Instant;
import java.util.UUID;

/**
 * A transfer as one of its two parties sees it.
 *
 * @param direction    SENT or RECEIVED, from the caller's point of view
 * @param balanceAfter the caller's balance right after sending; only in the response to the send
 */
public record TransferResponse(UUID id, String direction, String fromUsername, String toUsername, long amount,
                               String currency, String note, String status, Instant createdAt, Long balanceAfter) {}
