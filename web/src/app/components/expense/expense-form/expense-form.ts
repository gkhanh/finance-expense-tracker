import { Component, OnInit, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterModule } from '@angular/router';
import { apiErrorMessage } from '../../../services/api-error';
import { newIdempotencyKey } from '../../../services/banking.service';
import { DataService, ExpenseInput, today } from '../../../services/data';
import { SidebarComponent } from '../../shared/sidebar';

export const CATEGORIES = ['Food', 'Rent', 'Utilities', 'Transportation', 'Entertainment', 'Healthcare', 'Other'];

/** Adds an expense, or changes the one named in the address. */
@Component({
  selector: 'app-expense-form',
  standalone: true,
  imports: [FormsModule, RouterModule, SidebarComponent],
  templateUrl: './expense-form.html',
  styleUrls: ['../../dashboard/dashboard.css', '../../shared/page.css', '../../shared/records.css'],
})
export class ExpenseFormComponent implements OnInit {
  private readonly data = inject(DataService);
  private readonly router = inject(Router);
  private readonly id = inject(ActivatedRoute).snapshot.paramMap.get('id');

  readonly isEditMode = this.id !== null;
  categories = CATEGORIES;
  description = '';
  category = '';
  amount: number | null = null;
  date = today();
  busy = false;
  error = '';
  private idempotencyKey: string | null = null;

  ngOnInit(): void {
    if (!this.id) {
      return;
    }
    this.busy = true;
    this.data.getExpense(this.id).subscribe({
      next: (expense) => {
        this.description = expense.description;
        this.category = expense.category;
        // One that is not in the list must not disappear by saving.
        this.categories = [...new Set([...CATEGORIES, expense.category])];
        this.amount = expense.amount;
        this.date = expense.date;
        this.busy = false;
      },
      // Stays busy: saving an empty form would overwrite the expense.
      error: (error) => (this.error = apiErrorMessage(error, 'Could not load the expense.')),
    });
  }

  /** Any edit makes it a different expense, which needs its own key. */
  changed(): void {
    this.idempotencyKey = null;
  }

  save(): void {
    if (this.busy) {
      return;
    }
    if (!this.description.trim() || !this.category || !this.amount || !this.date) {
      this.error = 'Please fill in every field.';
      return;
    }
    const input: ExpenseInput = { description: this.description.trim(), category: this.category, amount: this.amount, date: this.date };
    this.idempotencyKey ??= newIdempotencyKey();
    this.busy = true;
    this.error = '';
    const request = this.id ? this.data.updateExpense(this.id, input) : this.data.createExpense(input, this.idempotencyKey);
    request.subscribe({
      next: () => this.router.navigate(['/expenses']),
      error: (error) => {
        this.busy = false;
        this.error = apiErrorMessage(error, 'Could not save the expense. Try again.');
      },
    });
  }
}
