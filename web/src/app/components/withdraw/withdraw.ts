import { Component, OnInit, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { apiErrorCode, apiErrorMessage } from '../../services/api-error';
import { AuthService } from '../../services/auth';
import { BankingService, Withdrawal, formatVnd, newIdempotencyKey } from '../../services/banking.service';
import { SidebarComponent } from '../shared/sidebar';

const MESSAGES: Record<string, string> = {
  insufficient_funds: 'Your balance is too low for this withdrawal.',
  amount_out_of_range: 'Withdrawals must be between 10.000 ₫ and 50.000.000 ₫.',
  account_frozen: 'Your account is frozen. Please contact support.',
  account_not_ready: 'Your account is still being set up. Try again in a moment.',
  invalid_code: 'That code is not correct. Use the current code from your authenticator app.',
};

const STATUS_TEXT: Record<string, string> = {
  REQUESTED: 'Sending to the bank',
  SENT: 'With the bank',
  COMPLETED: 'Paid out',
  FAILED: 'Failed · money returned',
};

/**
 * Withdraw to a bank account.
 *
 * Like Send money, one Idempotency-Key per withdrawal the user means to make, kept while the
 * form is unchanged. Large amounts need step-up: the API answers 403 step_up_required, the
 * page asks for an authenticator code, gets a fresh token from identity and sends the same
 * request again with the same key. The first attempt was rolled back, so nothing is reserved
 * twice.
 */
@Component({
  selector: 'app-withdraw',
  standalone: true,
  imports: [FormsModule, SidebarComponent],
  templateUrl: './withdraw.html',
  styleUrls: ['../dashboard/dashboard.css', '../shared/page.css'],
})
export class WithdrawComponent implements OnInit {
  private readonly banking = inject(BankingService);
  private readonly auth = inject(AuthService);

  amount: number | null = null;
  beneficiaryAccount = '';
  beneficiaryName = '';
  busy = false;
  error = '';
  done: Withdrawal | null = null;
  needsStepUp = false;
  code = '';
  recent: Withdrawal[] = [];
  private idempotencyKey: string | null = null;

  readonly formatVnd = formatVnd;
  readonly statusText = (status: string) => STATUS_TEXT[status] ?? status;

  ngOnInit(): void {
    this.loadRecent();
  }

  loadRecent(): void {
    this.banking.withdrawals().subscribe({ next: (list) => (this.recent = list), error: () => {} });
  }

  changed(): void {
    this.idempotencyKey = null;
    this.needsStepUp = false;
    this.error = '';
  }

  submit(): void {
    if (this.busy || !this.amount || !this.beneficiaryAccount.trim() || !this.beneficiaryName.trim()) {
      return;
    }
    this.idempotencyKey ??= newIdempotencyKey();
    this.busy = true;
    this.error = '';
    this.done = null;
    this.banking
      .withdraw({ amount: this.amount, beneficiaryAccount: this.beneficiaryAccount.trim(),
        beneficiaryName: this.beneficiaryName.trim() }, this.idempotencyKey)
      .subscribe({
        next: (withdrawal) => {
          this.busy = false;
          this.done = withdrawal;
          this.needsStepUp = false;
          this.amount = null;
          this.beneficiaryAccount = '';
          this.beneficiaryName = '';
          this.idempotencyKey = null;
          this.loadRecent();
        },
        error: (error) => {
          this.busy = false;
          const code = apiErrorCode(error);
          if (code === 'step_up_required') {
            this.needsStepUp = true;
            return;
          }
          this.error = (code && MESSAGES[code]) || apiErrorMessage(error, 'The withdrawal could not be sent. Try again.');
        },
      });
  }

  /** Proves the second factor, then retries the same withdrawal (same key). */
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
        this.submit();
      },
      error: (error) => {
        this.busy = false;
        const code = apiErrorCode(error);
        this.error = (code && MESSAGES[code]) || apiErrorMessage(error, 'The code could not be checked. Try again.');
      },
    });
  }
}
