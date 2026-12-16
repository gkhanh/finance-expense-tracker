import { DatePipe } from '@angular/common';
import { Component, OnInit, inject } from '@angular/core';
import { RouterModule } from '@angular/router';
import { apiErrorMessage } from '../../../services/api-error';
import { formatVnd } from '../../../services/banking.service';
import { DataService, Expense } from '../../../services/data';
import { SidebarComponent } from '../../shared/sidebar';

@Component({
  selector: 'app-expense-list',
  standalone: true,
  imports: [DatePipe, RouterModule, SidebarComponent],
  templateUrl: './expense-list.html',
  styleUrls: ['../../dashboard/dashboard.css', '../../shared/page.css', '../../shared/records.css'],
})
export class ExpenseListComponent implements OnInit {
  private readonly data = inject(DataService);

  expenses: Expense[] = [];
  hasMore = false;
  loading = false;
  error = '';

  readonly formatVnd = formatVnd;

  ngOnInit(): void {
    this.load();
  }

  /** The first page, or the one after what is already shown. */
  load(): void {
    this.loading = true;
    this.error = '';
    this.data.getExpenses(this.expenses.length).subscribe({
      next: (page) => {
        this.expenses = [...this.expenses, ...page.items];
        this.hasMore = page.hasMore;
        this.loading = false;
      },
      error: (error) => {
        this.loading = false;
        this.error = apiErrorMessage(error, 'Could not load your expenses.');
      },
    });
  }

  deleteExpense(expense: Expense): void {
    if (!confirm(`Delete "${expense.description}"?`)) {
      return;
    }
    this.error = '';
    this.data.deleteExpense(expense.id).subscribe({
      next: () => (this.expenses = this.expenses.filter((e) => e.id !== expense.id)),
      error: (error) => (this.error = apiErrorMessage(error, 'Could not delete the expense.')),
    });
  }
}
