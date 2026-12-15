import { Component, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterModule } from '@angular/router';
import { apiErrorCode, apiErrorMessage } from '../../services/api-error';
import { AuthService } from '../../services/auth';
import { BankingService, Transfer, formatVnd, newIdempotencyKey } from '../../services/banking.service';
import { SidebarComponent } from '../shared/sidebar';

const MESSAGES: Record<string, string> = {
  recipient_not_found: 'No customer has that username.',
  self_transfer: 'You cannot send money to yourself.',
  insufficient_funds: 'Your balance is too low for this transfer.',
  amount_out_of_range: 'Amounts must be between 1.000 ₫ and 50.000.000 ₫.',
  daily_limit_exceeded: 'This would go over your daily limit of 100.000.000 ₫.',
  recipient_unavailable: 'This customer cannot receive money right now.',
  account_frozen: 'Your account is frozen. Please contact support.',
  invalid_code: 'That code is not correct. Use the current code from your authenticator app.',
  account_not_ready: 'Your account is still being set up. Try again in a moment.',
};

/**
 * Send money to another customer by username.
 *
 * Idempotency: one key per transfer the user means to make. The key is kept while the form is
 * unchanged, so pressing Send again after a timeout or a double click retries the same
 * transfer and the server moves the money once. Editing the form or a successful send starts
 * a new key, because that is a new transfer.
 *
 * Large transfers need step-up, exactly as in Withdraw: 403 step_up_required, a code, a fresh
 * token, then the same request with the same key.
 */
@Component({
  selector: 'app-send-money',
  standalone: true,
  imports: [FormsModule, RouterModule, SidebarComponent],
  templateUrl: './send-money.html',
  styleUrls: ['../dashboard/dashboard.css', '../shared/page.css'],
})
export class SendMoneyComponent {
  private readonly banking = inject(BankingService);
  private readonly auth = inject(AuthService);

  toUsername = '';
  amount: number | null = null;
  note = '';
  busy = false;
  error = '';
  sent: Transfer | null = null;
  needsStepUp = false;
  code = '';
  private idempotencyKey: string | null = null;

  readonly formatVnd = formatVnd;

  /** Any edit makes it a different transfer, which needs its own key. */
  changed(): void {
    this.idempotencyKey = null;
    this.needsStepUp = false;
    this.error = '';
  }

  send(): void {
    if (this.busy || !this.toUsername.trim() || !this.amount) {
      return;
    }
    this.idempotencyKey ??= newIdempotencyKey();
    this.busy = true;
    this.error = '';
    this.sent = null;
    const note = this.note.trim();
    this.banking
      .transfer({ toUsername: this.toUsername.trim(), amount: this.amount, currency: 'VND', ...(note ? { note } : {}) },
        this.idempotencyKey)
      .subscribe({
        next: (transfer) => {
          this.sent = transfer;
          this.busy = false;
          this.needsStepUp = false;
          this.toUsername = '';
          this.amount = null;
          this.note = '';
          this.idempotencyKey = null;
        },
        error: (error) => {
          this.busy = false;
          const code = apiErrorCode(error);
          if (code === 'step_up_required') {
            this.needsStepUp = true;
            return;
          }
          this.error = (code && MESSAGES[code]) || apiErrorMessage(error, 'The transfer could not be sent. Try again.');
        },
      });
  }

  /** Proves the second factor, then sends the same transfer again (same key). */
  confirmStepUp(): void {
    if (this.busy || !/^\d{6}$/.test(this.code)) {
      return;
    }
    this.busy = true;
    this.error = '';
    this.auth.stepUp(this.code).subscribe({
      next: () => {
        this.busy = false;
        this.code = '';
        this.send();
      },
      error: (error) => {
        this.busy = false;
        const code = apiErrorCode(error);
        this.error = (code && MESSAGES[code]) || apiErrorMessage(error, 'The code could not be checked. Try again.');
      },
    });
  }
}
