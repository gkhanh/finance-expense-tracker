import { Routes } from '@angular/router';
import { DashboardComponent } from './components/dashboard/dashboard';
import { ForgotPasswordComponent } from './components/forgot-password/forgot-password';
import { LoginComponent } from './components/login/login';
import { RegisterComponent } from './components/register/register';
import { SettingsComponent } from './components/settings/settings';
import { authGuard, guestGuard } from './guards/auth.guard';

export const routes: Routes = [
  { path: 'login', component: LoginComponent, canActivate: [guestGuard] },
  { path: 'register', component: RegisterComponent, canActivate: [guestGuard] },
  { path: 'forgot-password', component: ForgotPasswordComponent, canActivate: [guestGuard] },

  { path: 'dashboard', component: DashboardComponent, canActivate: [authGuard] },
  { path: 'settings', component: SettingsComponent, canActivate: [authGuard] },

  { path: '', redirectTo: '/dashboard', pathMatch: 'full' },
  { path: '**', redirectTo: '/dashboard' },
];
