import { DatePipe } from '@angular/common';
import { Component, OnInit, inject } from '@angular/core';
import { apiErrorMessage } from '../../services/api-error';
import { AppNotification, NotificationService } from '../../services/notification.service';
import { SidebarComponent } from '../shared/sidebar';

/** The in-app feed, newest first. Paging works like History: the server's cursor goes back as is. */
@Component({
  selector: 'app-notifications',
  standalone: true,
  imports: [DatePipe, SidebarComponent],
  templateUrl: './notifications.html',
  styleUrls: ['../dashboard/dashboard.css', '../shared/page.css', './notifications.css'],
})
export class NotificationsComponent implements OnInit {
  private readonly notifications = inject(NotificationService);

  readonly unread = this.notifications.unread;
  items: AppNotification[] = [];
  nextCursor: string | null = null;
  loading = false;
  error = '';

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.loading = true;
    this.error = '';
    this.notifications.feed(20, this.nextCursor).subscribe({
      next: (page) => {
        this.items = [...this.items, ...page.items];
        this.nextCursor = page.nextCursor;
        this.loading = false;
      },
      error: (error) => {
        this.loading = false;
        this.error = apiErrorMessage(error, 'Could not load your notifications.');
      },
    });
  }

  open(item: AppNotification): void {
    if (item.readAt) {
      return;
    }
    this.notifications.markRead(item.id).subscribe({
      next: () => this.setRead((entry) => entry.id === item.id),
      error: (error) => (this.error = apiErrorMessage(error, 'Could not mark it as read.')),
    });
  }

  markAllRead(): void {
    this.notifications.markAllRead().subscribe({
      next: () => this.setRead(() => true),
      error: (error) => (this.error = apiErrorMessage(error, 'Could not mark them as read.')),
    });
  }

  private setRead(matches: (entry: AppNotification) => boolean): void {
    const now = new Date().toISOString();
    this.items = this.items.map((entry) =>
      !entry.readAt && matches(entry) ? { ...entry, readAt: now } : entry,
    );
  }
}
