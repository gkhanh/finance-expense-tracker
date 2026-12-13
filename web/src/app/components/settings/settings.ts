import { Component, inject } from '@angular/core';
import { AuthService } from '../../services/auth';
import { apiErrorMessage } from '../../services/api-error';
import { UserService } from '../../services/user.service';
import { SidebarComponent } from '../shared/sidebar';

const MAX_AVATAR_BYTES = 2 * 1024 * 1024;

@Component({
  selector: 'app-settings',
  standalone: true,
  imports: [SidebarComponent],
  templateUrl: './settings.html',
  styleUrls: ['./settings.css'],
})
export class SettingsComponent {
  private readonly auth = inject(AuthService);
  private readonly users = inject(UserService);

  readonly user = this.auth.user;
  selectedFile: File | null = null;
  message = '';
  error = '';
  busy = false;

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
