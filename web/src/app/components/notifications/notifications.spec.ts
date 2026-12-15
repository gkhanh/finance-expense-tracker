import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { SocialAuthService } from '@abacritt/angularx-social-login';
import { NotificationsComponent } from './notifications';

function entry(id: string, readAt: string | null = null) {
  return { id, kind: 'TRANSFER_RECEIVED', title: 'title ' + id, body: 'body ' + id,
    createdAt: '2026-12-15T10:00:00Z', readAt };
}

describe('NotificationsComponent', () => {
  let fixture: ComponentFixture<NotificationsComponent>;
  let http: HttpTestingController;
  const page = () => fixture.nativeElement as HTMLElement;
  // The sidebar asks with limit=1, only for the count; the page asks for 20 entries.
  const feedRequest = () => http.expectOne((r) => r.url === '/api/notifications' && r.params.get('limit') === '20');

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [NotificationsComponent],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: SocialAuthService, useValue: { signOut: () => Promise.resolve() } },
      ],
    }).compileComponents();
    fixture = TestBed.createComponent(NotificationsComponent);
    http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
  });

  async function show(items: unknown[], unreadCount: number, nextCursor: string | null = null) {
    feedRequest().flush({ items, unreadCount, nextCursor });
    await fixture.whenStable();
    fixture.detectChanges();
  }

  it('shows the feed and the same unread count in the sidebar', async () => {
    await show([entry('1'), entry('2', '2026-12-15T11:00:00Z')], 1);

    expect(page().textContent).toContain('title 1');
    expect(page().querySelectorAll('.feed .unread').length).toBe(1);
    expect(page().querySelector('.badge')?.textContent).toBe('1');
  });

  it('marks one entry as read when it is opened', async () => {
    await show([entry('1')], 1);

    page().querySelector<HTMLButtonElement>('.feed button')!.click();
    const request = http.expectOne('/api/notifications/1/read');
    expect(request.request.method).toBe('PUT');
    request.flush(null);
    fixture.detectChanges();

    expect(page().querySelector('.unread')).toBeNull();
    expect(page().querySelector('.badge')).toBeNull();
  });

  it('marks everything as read', async () => {
    await show([entry('1'), entry('2')], 2);

    fixture.componentInstance.markAllRead();
    http.expectOne('/api/notifications/read-all').flush(null);
    fixture.detectChanges();

    expect(page().querySelectorAll('.unread').length).toBe(0);
    expect(page().textContent).toContain('You are up to date.');
  });

  it('loads older entries with the cursor', async () => {
    await show([entry('1')], 0, 'abc');

    fixture.componentInstance.load();
    const next = feedRequest();
    expect(next.request.params.get('cursor')).toBe('abc');
    next.flush({ items: [entry('2')], unreadCount: 0, nextCursor: null });

    expect(fixture.componentInstance.items.map((i) => i.id)).toEqual(['1', '2']);
  });
});
