import { Routes } from '@angular/router';
import { DashboardComponent } from './components/dashboard/dashboard';
import { ExpenseFormComponent } from './components/expense/expense-form/expense-form';
import { ExpenseListComponent } from './components/expense/expense-list/expense-list';
import { ForgotPasswordComponent } from './components/forgot-password/forgot-password';
import { LoginComponent } from './components/login/login';
import { NotificationsComponent } from './components/notifications/notifications';
import { RegisterComponent } from './components/register/register';
import { RevenueFormComponent } from './components/revenue/revenue-form/revenue-form';
import { RevenueListComponent } from './components/revenue/revenue-list/revenue-list';
import { SettingsComponent } from './components/settings/settings';
import { adminGuard, authGuard, customerGuard, guestGuard, staffGuard } from './guards/auth.guard';

export const routes: Routes = [
  { path: 'login', component: LoginComponent, canActivate: [guestGuard] },
  { path: 'register', component: RegisterComponent, canActivate: [guestGuard] },
  { path: 'forgot-password', component: ForgotPasswordComponent, canActivate: [guestGuard] },

  { path: 'dashboard', component: DashboardComponent, canActivate: [customerGuard] },
  { path: 'expenses', component: ExpenseListComponent, canActivate: [customerGuard] },
  { path: 'expenses/add', component: ExpenseFormComponent, canActivate: [customerGuard] },
  { path: 'expenses/edit/:id', component: ExpenseFormComponent, canActivate: [customerGuard] },
  { path: 'revenues', component: RevenueListComponent, canActivate: [customerGuard] },
  { path: 'revenues/add', component: RevenueFormComponent, canActivate: [customerGuard] },
  { path: 'revenues/edit/:id', component: RevenueFormComponent, canActivate: [customerGuard] },

  // The wallet is an extra: loaded on demand, like the staff pages.
  {
    path: 'wallet',
    loadComponent: () => import('./components/wallet/wallet').then((m) => m.WalletComponent),
    canActivate: [customerGuard],
  },
  {
    path: 'send',
    loadComponent: () => import('./components/send-money/send-money').then((m) => m.SendMoneyComponent),
    canActivate: [customerGuard],
  },
  {
    path: 'history',
    loadComponent: () => import('./components/history/history').then((m) => m.HistoryComponent),
    canActivate: [customerGuard],
  },
  {
    path: 'deposit',
    loadComponent: () => import('./components/deposit/deposit').then((m) => m.DepositComponent),
    canActivate: [customerGuard],
  },
  {
    path: 'withdraw',
    loadComponent: () => import('./components/withdraw/withdraw').then((m) => m.WithdrawComponent),
    canActivate: [customerGuard],
  },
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
