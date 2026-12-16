import { DatePipe } from '@angular/common';
import { Component, OnInit, inject } from '@angular/core';
import { RouterModule } from '@angular/router';
import { apiErrorMessage } from '../../../services/api-error';
import { formatVnd } from '../../../services/banking.service';
import { DataService, Revenue } from '../../../services/data';
import { SidebarComponent } from '../../shared/sidebar';

@Component({
  selector: 'app-revenue-list',
  standalone: true,
  imports: [DatePipe, RouterModule, SidebarComponent],
  templateUrl: './revenue-list.html',
  styleUrls: ['../../dashboard/dashboard.css', '../../shared/page.css', '../../shared/records.css'],
})
export class RevenueListComponent implements OnInit {
  private readonly data = inject(DataService);

  revenues: Revenue[] = [];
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
    this.data.getRevenues(this.revenues.length).subscribe({
      next: (page) => {
        this.revenues = [...this.revenues, ...page.items];
        this.hasMore = page.hasMore;
        this.loading = false;
      },
      error: (error) => {
        this.loading = false;
        this.error = apiErrorMessage(error, 'Could not load your revenues.');
      },
    });
  }

  deleteRevenue(revenue: Revenue): void {
    if (!confirm(`Delete "${revenue.source}"?`)) {
      return;
    }
    this.error = '';
    this.data.deleteRevenue(revenue.id).subscribe({
      next: () => (this.revenues = this.revenues.filter((e) => e.id !== revenue.id)),
      error: (error) => (this.error = apiErrorMessage(error, 'Could not delete the revenue.')),
    });
  }
}
