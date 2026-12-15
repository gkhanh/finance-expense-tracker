import { Component, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AdminService, CustomerStatus, CustomerView } from '../../services/admin.service';
import { apiErrorMessage } from '../../services/api-error';
import { AuthService } from '../../services/auth';
import { formatVnd } from '../../services/banking.service';
import { SidebarComponent } from '../shared/sidebar';

/** Look one customer up by their exact username; an admin can freeze or unfreeze them. */
@Component({
  selector: 'app-customers',
  standalone: true,
  imports: [FormsModule, SidebarComponent],
  templateUrl: './customers.html',
  styleUrls: ['../dashboard/dashboard.css', '../shared/page.css', './admin.css'],
})
export class CustomersComponent {
  private readonly admin = inject(AdminService);
  readonly canFreeze = inject(AuthService).isAdmin();
  readonly formatVnd = formatVnd;

  username = '';
  reason = '';
  customer: CustomerView | null = null;
  busy = false;
  error = '';

  find(): void {
    this.customer = null;
    this.reason = '';
    this.call(this.admin.customer(this.username.trim()), 'Could not load this customer.');
  }

  setStatus(status: CustomerStatus): void {
    this.call(this.admin.setStatus(this.customer!.id, status, this.reason.trim()), 'Could not change the status.');
  }

  private call(request: ReturnType<AdminService['customer']>, fallback: string): void {
    this.busy = true;
    this.error = '';
    request.subscribe({
      next: (customer) => {
        this.busy = false;
        this.reason = '';
        this.customer = customer;
      },
      error: (error) => {
        this.busy = false;
        this.error = apiErrorMessage(error, fallback);
      },
    });
  }
}
