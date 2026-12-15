package com.financetracker.core.ledger;

import com.financetracker.core.shared.web.ApiException;
import org.springframework.http.HttpStatus;

/** A closed wallet takes no postings, whoever asks. */
public class AccountClosedException extends ApiException {

    public AccountClosedException() {
        super(HttpStatus.CONFLICT, "account_closed", "This account is closed.");
    }
}
