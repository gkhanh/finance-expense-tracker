import { Component, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { AuthService } from '../../services/auth';
import { apiErrorCode, apiErrorMessage } from '../../services/api-error';
import { BankingService, newIdempotencyKey } from '../../services/banking.service';
import { UserService } from '../../services/user.service';
import { SidebarComponent } from '../shared/sidebar';

const CLOSE_MESSAGES: Record<string, string> = {
  balance_not_zero: 'There is still money in your account. Send or withdraw it first.',
  withdrawal_in_progress: 'A withdrawal is still on its way. Try again when it is paid out.',
  account_frozen: 'Your account is frozen and cannot be closed. Please contact support.',
  invalid_code: 'That code is not correct. Use the current code from your authenticator app.',
};

const MAX_AVATAR_BYTES = 2 * 1024 * 1024;

@Component({
  selector: 'app-settings',
  standalone: true,
  imports: [FormsModule, SidebarComponent],
  templateUrl: './settings.html',
  styleUrls: ['./settings.css'],
})
export class SettingsComponent {
  private readonly auth = inject(AuthService);
  private readonly users = inject(UserService);
  private readonly banking = inject(BankingService);
  private readonly router = inject(Router);

  readonly isStaff = this.auth.isStaff();

  readonly user = this.auth.user;
  selectedFile: File | null = null;
  message = '';
  error = '';
  busy = false;

  /** Closing cannot be undone: the user types their username to confirm. */
  confirmUsername = '';
  closing = false;
  needsStepUp = false;
  code = '';
  closeError = '';
  private closeKey: string | null = null;

  onFileSelected(event: Event): void {
    const input = event.target as HTMLInputElement;
    this.selectedFile = input.files?.[0] ?? null;
    this.message = '';
    this.error = '';
    // A quick check for the user's sake; the server checks the real content and size again.
    if (this.selectedFile && this.selectedFile.size > MAX_AVATAR_BYTES) {
      this.error = 'The image must be 2 MB or smaller.';
      this.selectedFile = null;
    }
  }

  uploadAvatar(): void {
    if (!this.selectedFile) {
      return;
    }
    this.busy = true;
    this.users.uploadAvatar(this.selectedFile).subscribe({
      next: (profile) => {
        this.user.set(profile);
        this.done('Avatar updated.');
        this.selectedFile = null;
      },
      error: (error) => this.failed(error, 'Could not update the avatar.'),
    });
  }

  removeAvatar(): void {
    this.busy = true;
    this.users.removeAvatar().subscribe({
      next: () => {
        const current = this.user();
        if (current) {
          this.user.set({ ...current, avatarUrl: null });
        }
        this.done('Avatar removed.');
      },
      error: (error) => this.failed(error, 'Could not remove the avatar.'),
    });
  }

  /** One Idempotency-Key per attempt to close, kept while the answer is "prove it is you first". */
  closeAccount(): void {
    if (this.closing || this.confirmUsername !== this.user()?.username) {
      return;
    }
    this.closeKey ??= newIdempotencyKey();
    this.closing = true;
    this.closeError = '';
    this.banking.closeAccount(this.closeKey).subscribe({
      next: () =>
        this.auth.logout().subscribe({ complete: () => this.router.navigate(['/login'], { queryParams: { closed: 1 } }) }),
      error: (error) => {
        this.closing = false;
        if (apiErrorCode(error) === 'step_up_required') {
          this.needsStepUp = true;
          return;
        }
        this.closeFailed(error, 'The account could not be closed. Try again.');
      },
    });
  }

  /** Proves the second factor, then sends the same request again. */
  confirmStepUp(): void {
    if (this.closing || !/^\d{6}$/.test(this.code)) {
      return;
    }
    this.closing = true;
    this.closeError = '';
    this.auth.stepUp(this.code).subscribe({
      next: () => {
        this.closing = false;
        this.code = '';
        this.needsStepUp = false;
        this.closeAccount();
      },
      error: (error) => {
        this.closing = false;
        this.closeFailed(error, 'The code could not be checked. Try again.');
      },
    });
  }

  private closeFailed(error: unknown, fallback: string): void {
    const code = apiErrorCode(error);
    this.closeError = (code && CLOSE_MESSAGES[code]) || apiErrorMessage(error, fallback);
  }

  private done(message: string): void {
    this.busy = false;
    this.message = message;
    this.error = '';
  }

  private failed(error: unknown, fallback: string): void {
    this.busy = false;
    this.message = '';
    this.error = apiErrorMessage(error, fallback);
  }
}
