import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject, signal } from '@angular/core';
import { Observable, tap } from 'rxjs';
import { API_CONFIG } from '../config';

export interface AppNotification {
  id: string;
  kind: string;
  title: string;
  body: string;
  createdAt: string;
  /** null while unread. */
  readAt: string | null;
}

export interface NotificationPage {
  items: AppNotification[];
  unreadCount: number;
  nextCursor: string | null;
}

/**
 * notification-service's feed. The unread count lives here in one signal, so the sidebar and
 * the Notifications page always show the same number.
 */
@Injectable({ providedIn: 'root' })
export class NotificationService {
  private readonly http = inject(HttpClient);
  private readonly api = `${API_CONFIG.apiUrl}/notifications`;

  readonly unread = signal(0);

  feed(limit = 20, cursor: string | null = null): Observable<NotificationPage> {
    let params = new HttpParams().set('limit', limit);
    if (cursor) {
      params = params.set('cursor', cursor);
    }
    return this.http
      .get<NotificationPage>(this.api, { params })
      .pipe(tap((page) => this.unread.set(page.unreadCount)));
  }

  /** Only the count matters here. A failure is ignored: a missing badge must not break a page. */
  refreshUnread(): void {
    this.feed(1).subscribe({ error: () => {} });
  }

  markRead(id: string): Observable<void> {
    return this.http
      .put<void>(`${this.api}/${id}/read`, {})
      .pipe(tap(() => this.unread.update((count) => Math.max(0, count - 1))));
  }

  markAllRead(): Observable<void> {
    return this.http.put<void>(`${this.api}/read-all`, {}).pipe(tap(() => this.unread.set(0)));
  }
}
