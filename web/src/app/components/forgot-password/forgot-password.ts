import { Component, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterModule } from '@angular/router';
import { AuthService } from '../../services/auth';
import { apiErrorMessage } from '../../services/api-error';
import { PASSWORD_POLICY, PASSWORD_POLICY_MESSAGE } from '../register/register';

/**
 * Password reset in two steps. The server answers step 1 the same way for every email, so this
 * page never learns (or shows) whether the address is registered.
 */
@Component({
  selector: 'app-forgot-password',
  standalone: true,
  imports: [FormsModule, RouterModule],
  templateUrl: './forgot-password.html',
  styleUrls: ['./forgot-password.css'],
})
export class ForgotPasswordComponent {
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);

  email = '';
  code = '';
  newPassword = '';
  confirmPassword = '';

  challengeId: string | null = null;
  infoMessage: string | null = null;
  errorMessage: string | null = null;
  loading = false;

  onRequestCode(): void {
    this.loading = true;
    this.errorMessage = null;
    this.auth.forgotPassword(this.email.trim()).subscribe({
      next: (response) => {
        this.loading = false;
        this.challengeId = response.challengeId;
        this.infoMessage = response.message;
      },
      error: (error) => {
        this.loading = false;
        this.errorMessage = apiErrorMessage(error, 'Could not send the code. Please try again.');
      },
    });
  }

  onReset(): void {
    if (!this.challengeId) {
      return;
    }
    if (this.newPassword !== this.confirmPassword) {
      this.errorMessage = 'The passwords do not match.';
      return;
    }
    if (!PASSWORD_POLICY.test(this.newPassword)) {
      this.errorMessage = PASSWORD_POLICY_MESSAGE;
      return;
    }
    this.loading = true;
    this.errorMessage = null;
    this.auth.resetPassword(this.challengeId, this.code.trim(), this.newPassword).subscribe({
      next: () => this.router.navigate(['/login'], { queryParams: { reset: 1 } }),
      error: (error) => {
        this.loading = false;
        this.errorMessage = apiErrorMessage(error, 'Could not reset the password. Please try again.');
      },
    });
  }

  startOver(): void {
    this.challengeId = null;
    this.code = '';
    this.newPassword = '';
    this.confirmPassword = '';
    this.infoMessage = null;
    this.errorMessage = null;
  }
}
