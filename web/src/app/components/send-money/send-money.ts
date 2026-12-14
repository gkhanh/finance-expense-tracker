import { Component, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterModule } from '@angular/router';
import { apiErrorCode, apiErrorMessage } from '../../services/api-error';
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
  account_not_ready: 'Your account is still being set up. Try again in a moment.',
};

/**
 * Send money to another customer by username.
 *
 * Idempotency: one key per transfer the user means to make. The key is kept while the form is
 * unchanged, so pressing Send again after a timeout or a double click retries the same
 * transfer and the server moves the money once. Editing the form or a successful send starts
 * a new key, because that is a new transfer.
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

  toUsername = '';
  amount: number | null = null;
  note = '';
  busy = false;
  error = '';
  sent: Transfer | null = null;
  private idempotencyKey: string | null = null;

  readonly formatVnd = formatVnd;

  /** Any edit makes it a different transfer, which needs its own key. */
  changed(): void {
    this.idempotencyKey = null;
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
          this.toUsername = '';
          this.amount = null;
          this.note = '';
          this.idempotencyKey = null;
        },
        error: (error) => {
          this.busy = false;
          const code = apiErrorCode(error);
          this.error = (code && MESSAGES[code]) || apiErrorMessage(error, 'The transfer could not be sent. Try again.');
        },
      });
  }
}
