import { DatePipe } from '@angular/common';
import { Component, OnInit, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { forkJoin } from 'rxjs';
import { AdminService, OpenWithdrawal, ReconIssue, ReconRun } from '../../services/admin.service';
import { apiErrorMessage } from '../../services/api-error';
import { formatVnd } from '../../services/banking.service';
import { SidebarComponent } from '../shared/sidebar';

const KINDS: Record<ReconIssue['kind'], string> = {
  MISSING_IN_LEDGER: 'The bank moved money we did not book',
  MISSING_AT_BANK: 'We booked money the bank did not move',
  AMOUNT_MISMATCH: 'The amounts differ',
  UNMATCHED_DEPOSIT: 'Money for an unknown account number',
};

/** Reconciliation with the bank, and payouts that do not finish. */
@Component({
  selector: 'app-operations',
  standalone: true,
  imports: [DatePipe, FormsModule, SidebarComponent],
  templateUrl: './operations.html',
  styleUrls: ['../dashboard/dashboard.css', '../shared/page.css', './admin.css'],
})
export class OperationsComponent implements OnInit {
  private readonly admin = inject(AdminService);

  readonly kinds = KINDS;
  readonly formatVnd = formatVnd;
  runs: ReconRun[] = [];
  issues: ReconIssue[] = [];
  withdrawals: OpenWithdrawal[] = [];
  /** The note being typed for each issue, by issue id. */
  notes: Record<string, string> = {};
  day = '';
  busy = false;
  error = '';
  info = '';

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    forkJoin({
      runs: this.admin.runs(),
      issues: this.admin.issues('OPEN'),
      withdrawals: this.admin.withdrawalsNeedingAttention(),
    }).subscribe({
      next: (data) => Object.assign(this, data),
      error: (error) => (this.error = apiErrorMessage(error, 'Could not load the operations overview.')),
    });
  }

  reconcile(): void {
    this.start();
    this.admin.reconcile(this.day).subscribe({
      next: (run) => {
        this.busy = false;
        this.info = `${run.businessDate}: ${run.differences === 0 ? 'no differences' : run.differences + ' differences'}.`;
        this.load();
      },
      error: (error) => this.fail(error, 'Could not reconcile this day.'),
    });
  }

  resolve(issue: ReconIssue): void {
    this.start();
    this.admin.resolve(issue.id, this.notes[issue.id].trim()).subscribe({
      next: () => {
        this.busy = false;
        this.issues = this.issues.filter((open) => open.id !== issue.id);
      },
      error: (error) => this.fail(error, 'Could not resolve this issue.'),
    });
  }

  private start(): void {
    this.busy = true;
    this.error = '';
    this.info = '';
  }

  private fail(error: unknown, fallback: string): void {
    this.busy = false;
    this.error = apiErrorMessage(error, fallback);
  }
}
