import { DatePipe } from '@angular/common';
import { Component, OnInit, inject } from '@angular/core';
import { RouterModule } from '@angular/router';
import { apiErrorCode, apiErrorMessage } from '../../services/api-error';
import { AuthService } from '../../services/auth';
import { Account, BankingService, Transaction, formatVnd, newIdempotencyKey } from '../../services/banking.service';
import { UserService } from '../../services/user.service';
import { SidebarComponent } from '../shared/sidebar';

const RECENT = 5;
const DEMO_TOP_UP = 1_000_000;

/** Overview: balance, recent activity and the profile. */
@Component({
  selector: 'app-dashboard',
  standalone: true,
  imports: [DatePipe, RouterModule, SidebarComponent],
  templateUrl: './dashboard.html',
  styleUrls: ['./dashboard.css', '../shared/page.css'],
})
export class DashboardComponent implements OnInit {
  private readonly auth = inject(AuthService);
  private readonly users = inject(UserService);
  private readonly banking = inject(BankingService);

  readonly user = this.auth.user;
  readonly formatVnd = formatVnd;
  readonly demoTopUp = DEMO_TOP_UP;
  avatarFailed = false;

  account: Account | null = null;
  /** The wallet is opened from an event right after sign-up, so it can lag a few seconds. */
  accountPending = false;
  recent: Transaction[] = [];
  sandbox = false;
  busy = false;
  error = '';

  ngOnInit(): void {
    // The session already carries the profile; reload it so changes made elsewhere show up.
    this.users.getCurrentUser().subscribe({
      next: (profile) => this.user.set(profile),
      error: () => {
        // The interceptor already sends the user to /login if the session is gone.
      },
    });
    this.loadAccount();
    this.banking.sandbox().subscribe({
      next: (info) => (this.sandbox = info.enabled),
      error: () => (this.sandbox = false), // 404 when the sandbox is off
    });
  }

  loadAccount(): void {
    this.banking.account().subscribe({
      next: (account) => {
        this.account = account;
        this.accountPending = false;
        this.banking.transactions(RECENT).subscribe({ next: (page) => (this.recent = page.items) });
      },
      error: (error) => {
        this.accountPending = apiErrorCode(error) === 'account_not_ready';
        if (!this.accountPending) {
          this.error = apiErrorMessage(error, 'Could not load your account.');
        }
      },
    });
  }

  /** Demo money (sandbox only). A new key per click: each click is meant as a new top-up. */
  addDemoMoney(): void {
    this.busy = true;
    this.error = '';
    this.banking.topUp(DEMO_TOP_UP, newIdempotencyKey()).subscribe({
      next: () => {
        this.busy = false;
        this.loadAccount();
      },
      error: (error) => {
        this.busy = false;
        this.error = apiErrorMessage(error, 'Could not add demo money.');
      },
    });
  }

  initial(): string {
    return (this.user()?.username ?? '?').charAt(0).toUpperCase();
  }
}
