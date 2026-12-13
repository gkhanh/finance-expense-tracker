import { Component, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterModule } from '@angular/router';
import { AuthService } from '../../services/auth';
import { apiErrorMessage } from '../../services/api-error';

/** Same rule as the server: 10-72 characters with a digit, a lowercase, an uppercase and a symbol. */
export const PASSWORD_POLICY = /^(?=.*[0-9])(?=.*[a-z])(?=.*[A-Z])(?=.*[^A-Za-z0-9]).{10,72}$/;
export const PASSWORD_POLICY_MESSAGE =
  'Use 10 to 72 characters with a digit, a lowercase letter, an uppercase letter and a symbol.';

@Component({
  selector: 'app-register',
  standalone: true,
  imports: [FormsModule, RouterModule],
  templateUrl: './register.html',
  styleUrls: ['./register.css'],
})
export class RegisterComponent {
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);

  username = '';
  email = '';
  password = '';
  confirmPassword = '';
  errorMessage: string | null = null;
  loading = false;

  onRegister(): void {
    if (this.password !== this.confirmPassword) {
      this.errorMessage = 'The passwords do not match.';
      return;
    }
    if (!PASSWORD_POLICY.test(this.password)) {
      this.errorMessage = PASSWORD_POLICY_MESSAGE;
      return;
    }
    this.errorMessage = null;
    this.loading = true;
    this.auth.register(this.username.trim(), this.email.trim(), this.password).subscribe({
      next: () => this.router.navigate(['/login'], { queryParams: { registered: 1 } }),
      error: (error) => {
        this.loading = false;
        this.errorMessage = apiErrorMessage(error, 'Registration failed. Please try again.');
      },
    });
  }
}
