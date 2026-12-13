import { DatePipe } from '@angular/common';
import { Component, OnInit, inject } from '@angular/core';
import { RouterModule } from '@angular/router';
import { AuthService } from '../../services/auth';
import { UserService } from '../../services/user.service';
import { SidebarComponent } from '../shared/sidebar';

/**
 * Overview page. In this release it shows the profile; accounts, balance and transfers are
 * added with banking-core in the next milestone.
 */
@Component({
  selector: 'app-dashboard',
  standalone: true,
  imports: [DatePipe, RouterModule, SidebarComponent],
  templateUrl: './dashboard.html',
  styleUrls: ['./dashboard.css'],
})
export class DashboardComponent implements OnInit {
  private readonly auth = inject(AuthService);
  private readonly users = inject(UserService);

  readonly user = this.auth.user;
  avatarFailed = false;

  ngOnInit(): void {
    // The session already carries the profile; reload it so changes made elsewhere show up.
    this.users.getCurrentUser().subscribe({
      next: (profile) => this.user.set(profile),
      error: () => {
        // The interceptor already sends the user to /login if the session is gone.
      },
    });
  }

  initial(): string {
    return (this.user()?.username ?? '?').charAt(0).toUpperCase();
  }
}
