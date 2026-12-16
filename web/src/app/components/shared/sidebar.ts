import { Component, OnInit, computed, inject } from '@angular/core';
import { Router, RouterModule } from '@angular/router';
import { SocialAuthService } from '@abacritt/angularx-social-login';
import { AuthService } from '../../services/auth';
import { NotificationService } from '../../services/notification.service';

@Component({
  selector: 'app-sidebar',
  standalone: true,
  imports: [RouterModule],
  template: `
    <nav class="sidebar">
      <div class="logo">FINANCE<span>PRO</span></div>
      <ul>
        @if (staff()) {
          <li routerLink="/admin/operations" routerLinkActive="active">Operations</li>
          <li routerLink="/admin/customers" routerLinkActive="active">Customers</li>
          @if (admin()) {
            <li routerLink="/admin/activity" routerLinkActive="active">Activity</li>
          }
        } @else {
          <li routerLink="/dashboard" routerLinkActive="active">Overview</li>
          <li routerLink="/expenses" routerLinkActive="active">Expenses</li>
          <li routerLink="/revenues" routerLinkActive="active">Revenues</li>
          <li class="group">Wallet</li>
          <li routerLink="/wallet" routerLinkActive="active">Balance</li>
          <li routerLink="/send" routerLinkActive="active">Send money</li>
          <li routerLink="/deposit" routerLinkActive="active">Add money</li>
          <li routerLink="/withdraw" routerLinkActive="active">Withdraw</li>
          <li routerLink="/history" routerLinkActive="active">History</li>
          <li class="group">Account</li>
          <li routerLink="/notifications" routerLinkActive="active">
            Notifications
            @if (unread() > 0) {
              <span class="badge" [attr.aria-label]="unread() + ' unread'">{{ unread() > 99 ? '99+' : unread() }}</span>
            }
          </li>
        }
        <li routerLink="/settings" routerLinkActive="active">Settings</li>
        <li (click)="onLogout()" class="logout-item">Sign out</li>
      </ul>
    </nav>
  `,
  styles: [`
    .sidebar {
      width: 260px;
      height: 94vh;
      position: fixed;
      top: 3vh;
      left: 20px;
      background: rgba(30, 41, 59, 0.4);
      backdrop-filter: blur(15px);
      border: 1px solid rgba(255, 255, 255, 0.08);
      border-radius: 20px;
      padding: 25px;
      display: flex;
      flex-direction: column;
      box-sizing: border-box;
      z-index: 50;
      box-shadow: 0 4px 20px rgba(0, 0, 0, 0.2);
    }
    .logo {
      font-size: 1.6rem;
      font-weight: 800;
      color: white;
      margin-bottom: 24px;
      letter-spacing: -0.5px;
    }
    .logo span { color: #3b82f6; }
    /* Scrolls on low screens, so that signing out is always reachable. */
    ul { list-style: none; padding: 0; margin: 0; display: flex; flex-direction: column; flex: 1; overflow-y: auto; }
    li {
      padding: 11px 18px;
      margin-bottom: 4px;
      border-radius: 12px;
      color: #94a3b8;
      cursor: pointer;
      transition: all 0.2s ease;
      font-weight: 500;
    }
    li.group {
      padding: 14px 18px 4px;
      color: #64748b;
      font-size: 0.75rem;
      text-transform: uppercase;
      letter-spacing: 0.5px;
      cursor: default;
    }
    li:not(.group):hover { background-color: rgba(255, 255, 255, 0.05); color: #e2e8f0; transform: translateX(4px); }
    li.active {
      background: linear-gradient(90deg, rgba(59, 130, 246, 0.2) 0%, rgba(59, 130, 246, 0.05) 100%);
      color: #60a5fa;
      border-left: 3px solid #60a5fa;
    }
    .badge { float: right; padding: 1px 8px; border-radius: 999px; background: #3b82f6; color: white; font-size: 0.8rem; }
    .logout-item { margin-top: auto; color: #ef4444; }
    .logout-item:hover { background: rgba(239, 68, 68, 0.1); }
    @media (max-width: 1100px) { .sidebar { display: none; } }
  `],
})
export class SidebarComponent implements OnInit {
  private readonly auth = inject(AuthService);
  private readonly socialAuth = inject(SocialAuthService);
  private readonly router = inject(Router);
  private readonly notifications = inject(NotificationService);

  readonly unread = this.notifications.unread;
  readonly staff = computed(() => this.auth.isStaff());
  readonly admin = computed(() => this.auth.isAdmin());

  /** Every page has its own sidebar, so each navigation refreshes the count. No polling. */
  ngOnInit(): void {
    if (!this.staff()) {
      this.notifications.refreshUnread();
    }
  }

  /** Revokes the session on the server (the refresh token family), not just in this tab. */
  onLogout(): void {
    this.auth.logout().subscribe({
      complete: () => {
        this.socialAuth.signOut().catch(() => {});
        this.router.navigate(['/login']);
      },
    });
  }
}
