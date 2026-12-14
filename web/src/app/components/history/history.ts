import { DatePipe } from '@angular/common';
import { Component, OnInit, inject } from '@angular/core';
import { apiErrorMessage } from '../../services/api-error';
import { BankingService, Transaction, formatVnd } from '../../services/banking.service';
import { SidebarComponent } from '../shared/sidebar';

/**
 * The full statement, newest first. "Load more" passes the server's cursor back, so each page
 * starts exactly after the last line shown, even when new money arrives in between.
 */
@Component({
  selector: 'app-history',
  standalone: true,
  imports: [DatePipe, SidebarComponent],
  templateUrl: './history.html',
  styleUrls: ['../dashboard/dashboard.css', '../shared/page.css'],
})
export class HistoryComponent implements OnInit {
  static readonly PAGE_SIZE = 20;
  private readonly banking = inject(BankingService);

  items: Transaction[] = [];
  nextCursor: string | null = null;
  loading = false;
  error = '';

  readonly formatVnd = formatVnd;

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.loading = true;
    this.error = '';
    this.banking.transactions(HistoryComponent.PAGE_SIZE, this.nextCursor).subscribe({
      next: (page) => {
        this.items = [...this.items, ...page.items];
        this.nextCursor = page.nextCursor;
        this.loading = false;
      },
      error: (error) => {
        this.loading = false;
        this.error = apiErrorMessage(error, 'Could not load your history.');
      },
    });
  }
}
