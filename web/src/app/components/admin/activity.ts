import { DatePipe } from '@angular/common';
import { Component, OnInit, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AdminAction, AdminService, AuditEntry } from '../../services/admin.service';
import { apiErrorMessage } from '../../services/api-error';
import { SidebarComponent } from '../shared/sidebar';

const PAGE = 50;

/** What staff did (banking-core) and what happened to accounts (identity-service). Admins only. */
@Component({
  selector: 'app-activity',
  standalone: true,
  imports: [DatePipe, FormsModule, SidebarComponent],
  templateUrl: './activity.html',
  styleUrls: ['../dashboard/dashboard.css', '../shared/page.css', './admin.css'],
})
export class ActivityComponent implements OnInit {
  private readonly admin = inject(AdminService);

  actions: AdminAction[] = [];
  entries: AuditEntry[] = [];
  username = '';
  hasMore = false;
  error = '';

  ngOnInit(): void {
    this.admin.actions().subscribe({
      next: (actions) => (this.actions = actions),
      error: (error) => (this.error = apiErrorMessage(error, 'Could not load the staff actions.')),
    });
    this.search();
  }

  search(): void {
    this.entries = [];
    this.loadMore();
  }

  loadMore(): void {
    const last = this.entries.at(-1)?.id ?? null;
    this.admin.auditLog(this.username.trim(), last).subscribe({
      next: (page) => {
        this.entries = [...this.entries, ...page];
        this.hasMore = page.length === PAGE;
      },
      error: (error) => (this.error = apiErrorMessage(error, 'Could not load the security events.')),
    });
  }
}
