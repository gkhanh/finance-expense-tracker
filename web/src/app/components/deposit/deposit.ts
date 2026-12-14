import { Component, OnDestroy, OnInit, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { apiErrorMessage } from '../../services/api-error';
import { BankingService, DepositAccount, SandboxInfo, formatVnd } from '../../services/banking.service';
import { SidebarComponent } from '../shared/sidebar';

/**
 * Add money: the customer's own account number at the partner bank. Any bank transfer to it
 * reaches the wallet (the bank tells us by a signed webhook).
 *
 * In the sandbox a button asks the bank simulator to send such a transfer; the page then
 * watches the balance, because the money arrives a moment later, like a real transfer.
 */
@Component({
  selector: 'app-deposit',
  standalone: true,
  imports: [FormsModule, SidebarComponent],
  templateUrl: './deposit.html',
  styleUrls: ['../dashboard/dashboard.css', '../shared/page.css'],
})
export class DepositComponent implements OnInit, OnDestroy {
  private readonly banking = inject(BankingService);

  account: DepositAccount | null = null;
  sandbox: SandboxInfo | null = null;
  balance: number | null = null;
  amount: number | null = 500_000;
  busy = false;
  error = '';
  notice = '';
  copied = false;
  private poll: ReturnType<typeof setInterval> | null = null;

  readonly formatVnd = formatVnd;

  ngOnInit(): void {
    this.banking.depositAccount().subscribe({
      next: (account) => (this.account = account),
      error: (error) => (this.error = apiErrorMessage(error, 'Your account number could not be loaded.')),
    });
    this.banking.account().subscribe({ next: (account) => (this.balance = account.balance), error: () => {} });
    // 404 when the sandbox is off (production): the demo button simply does not show.
    this.banking.sandbox().subscribe({ next: (info) => (this.sandbox = info), error: () => (this.sandbox = null) });
  }

  ngOnDestroy(): void {
    this.stopPolling();
  }

  copy(): void {
    if (this.account) {
      navigator.clipboard?.writeText(this.account.accountNumber).then(() => (this.copied = true), () => {});
    }
  }

  simulateTransfer(): void {
    if (this.busy || !this.amount) {
      return;
    }
    this.busy = true;
    this.error = '';
    this.notice = '';
    const before = this.balance ?? 0;
    this.banking.sandboxBankTransfer(this.amount).subscribe({
      next: () => {
        this.busy = false;
        this.notice = 'The bank is sending the money. Your balance updates in a few seconds.';
        this.watchBalance(before);
      },
      error: (error) => {
        this.busy = false;
        this.error = apiErrorMessage(error, 'The bank could not send the transfer. Try again.');
      },
    });
  }

  /** Checks the balance every second for up to 20 s, until the deposit has arrived. */
  private watchBalance(before: number): void {
    this.stopPolling();
    let tries = 0;
    this.poll = setInterval(() => {
      tries++;
      this.banking.account().subscribe({
        next: (account) => {
          this.balance = account.balance;
          if (account.balance !== before) {
            this.notice = 'Money received.';
            this.stopPolling();
          }
        },
        error: () => {},
      });
      if (tries >= 20) {
        this.stopPolling();
      }
    }, 1000);
  }

  private stopPolling(): void {
    if (this.poll) {
      clearInterval(this.poll);
      this.poll = null;
    }
  }
}
