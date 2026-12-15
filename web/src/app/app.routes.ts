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
import { authGuard, guestGuard } from './guards/auth.guard';

export const routes: Routes = [
  { path: 'login', component: LoginComponent, canActivate: [guestGuard] },
  { path: 'register', component: RegisterComponent, canActivate: [guestGuard] },
  { path: 'forgot-password', component: ForgotPasswordComponent, canActivate: [guestGuard] },

  { path: 'dashboard', component: DashboardComponent, canActivate: [authGuard] },
  { path: 'send', component: SendMoneyComponent, canActivate: [authGuard] },
  { path: 'history', component: HistoryComponent, canActivate: [authGuard] },
  { path: 'deposit', component: DepositComponent, canActivate: [authGuard] },
  { path: 'withdraw', component: WithdrawComponent, canActivate: [authGuard] },
  { path: 'notifications', component: NotificationsComponent, canActivate: [authGuard] },
  { path: 'settings', component: SettingsComponent, canActivate: [authGuard] },

  { path: '', redirectTo: '/dashboard', pathMatch: 'full' },
  { path: '**', redirectTo: '/dashboard' },
];
