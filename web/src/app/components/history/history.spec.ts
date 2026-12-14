import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { SocialAuthService } from '@abacritt/angularx-social-login';
import { HistoryComponent } from './history';

function line(id: string, amount: number) {
  return { id, entryId: 'e' + id, type: 'P2P_TRANSFER', referenceId: 'r' + id, amount, balanceAfter: 0,
    currency: 'VND', description: 'line ' + id, createdAt: '2026-12-14T10:00:00Z' };
}

describe('HistoryComponent', () => {
  let fixture: ComponentFixture<HistoryComponent>;
  let http: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [HistoryComponent],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: SocialAuthService, useValue: { signOut: () => Promise.resolve() } },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(HistoryComponent);
    http = TestBed.inject(HttpTestingController);
  });

  it('loads the next page with the cursor and appends it', async () => {
    fixture.detectChanges();
    const first = http.expectOne((req) => req.url === '/api/transactions');
    expect(first.request.params.has('cursor')).toBe(false);
    first.flush({ items: [line('1', -1_000), line('2', 5_000)], nextCursor: 'abc' });
    await fixture.whenStable();
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('Load more');

    fixture.componentInstance.load();
    const second = http.expectOne((req) => req.url === '/api/transactions');
    expect(second.request.params.get('cursor')).toBe('abc');
    second.flush({ items: [line('3', 2_000)], nextCursor: null });
    await fixture.whenStable();
    fixture.detectChanges();

    expect(fixture.componentInstance.items.map((tx) => tx.id)).toEqual(['1', '2', '3']);
    expect((fixture.nativeElement as HTMLElement).textContent).not.toContain('Load more');
  });

  it('shows an empty state', async () => {
    fixture.detectChanges();
    http.expectOne((req) => req.url === '/api/transactions').flush({ items: [], nextCursor: null });
    await fixture.whenStable();
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('No transactions yet.');
  });
});
