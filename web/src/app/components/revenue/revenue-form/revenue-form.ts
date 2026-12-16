import { Component, OnInit, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterModule } from '@angular/router';
import { apiErrorMessage } from '../../../services/api-error';
import { newIdempotencyKey } from '../../../services/banking.service';
import { DataService, RevenueInput, today } from '../../../services/data';
import { SidebarComponent } from '../../shared/sidebar';

/** Adds a revenue, or changes the one named in the address. */
@Component({
  selector: 'app-revenue-form',
  standalone: true,
  imports: [FormsModule, RouterModule, SidebarComponent],
  templateUrl: './revenue-form.html',
  styleUrls: ['../../dashboard/dashboard.css', '../../shared/page.css', '../../shared/records.css'],
})
export class RevenueFormComponent implements OnInit {
  private readonly data = inject(DataService);
  private readonly router = inject(Router);
  private readonly id = inject(ActivatedRoute).snapshot.paramMap.get('id');

  readonly isEditMode = this.id !== null;
  source = '';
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
    this.data.getRevenue(this.id).subscribe({
      next: (revenue) => {
        this.source = revenue.source;
        this.amount = revenue.amount;
        this.date = revenue.date;
        this.busy = false;
      },
      // Stays busy: saving an empty form would overwrite the revenue.
      error: (error) => (this.error = apiErrorMessage(error, 'Could not load the revenue.')),
    });
  }

  /** Any edit makes it a different revenue, which needs its own key. */
  changed(): void {
    this.idempotencyKey = null;
  }

  save(): void {
    if (this.busy) {
      return;
    }
    if (!this.source.trim() || !this.amount || !this.date) {
      this.error = 'Please fill in every field.';
      return;
    }
    const input: RevenueInput = { source: this.source.trim(), amount: this.amount, date: this.date };
    this.idempotencyKey ??= newIdempotencyKey();
    this.busy = true;
    this.error = '';
    const request = this.id ? this.data.updateRevenue(this.id, input) : this.data.createRevenue(input, this.idempotencyKey);
    request.subscribe({
      next: () => this.router.navigate(['/revenues']),
      error: (error) => {
        this.busy = false;
        this.error = apiErrorMessage(error, 'Could not save the revenue. Try again.');
      },
    });
  }
}
