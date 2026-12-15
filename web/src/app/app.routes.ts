import { Routes } from '@angular/router';
import { DashboardComponent } from './components/dashboard/dashboard';
import { DepositComponent } from './components/deposit/deposit';
import { WithdrawComponent } from './components/withdraw/withdraw';
import { ForgotPasswordComponent } from './components/forgot-password/forgot-password';
import { HistoryComponent } from './components/history/history';
import { LoginComponent } from './components/login/login';
import { NotificationsComponent } from './components/notifications/notifications';
import { RegisterComponent } from './components/register/register';
import { SendMoneyComponent } from './components/send-money/send-money';
import { SettingsComponent } from './components/settings/settings';
import { adminGuard, authGuard, customerGuard, guestGuard, staffGuard } from './guards/auth.guard';

export const routes: Routes = [
  { path: 'login', component: LoginComponent, canActivate: [guestGuard] },
  { path: 'register', component: RegisterComponent, canActivate: [guestGuard] },
  { path: 'forgot-password', component: ForgotPasswordComponent, canActivate: [guestGuard] },

  { path: 'dashboard', component: DashboardComponent, canActivate: [customerGuard] },
  { path: 'send', component: SendMoneyComponent, canActivate: [customerGuard] },
  { path: 'history', component: HistoryComponent, canActivate: [customerGuard] },
  { path: 'deposit', component: DepositComponent, canActivate: [customerGuard] },
  { path: 'withdraw', component: WithdrawComponent, canActivate: [customerGuard] },
  { path: 'notifications', component: NotificationsComponent, canActivate: [customerGuard] },
  { path: 'settings', component: SettingsComponent, canActivate: [authGuard] },

  // Staff pages are loaded on demand: customers never download them.
  {
    path: 'admin/operations',
    loadComponent: () => import('./components/admin/operations').then((m) => m.OperationsComponent),
    canActivate: [staffGuard],
  },
  {
    path: 'admin/customers',
    loadComponent: () => import('./components/admin/customers').then((m) => m.CustomersComponent),
    canActivate: [staffGuard],
  },
  {
    path: 'admin/activity',
    loadComponent: () => import('./components/admin/activity').then((m) => m.ActivityComponent),
    canActivate: [adminGuard],
  },

  { path: '', redirectTo: '/dashboard', pathMatch: 'full' },
  { path: '**', redirectTo: '/dashboard' },
];
