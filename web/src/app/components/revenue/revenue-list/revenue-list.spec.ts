import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { SocialAuthService } from '@abacritt/angularx-social-login';
import { vi } from 'vitest';
import { RevenueListComponent } from './revenue-list';

const record = (id: string) => ({ id, currency: 'VND', amount: 45_000, source: 'Salary', date: '2026-12-10' });

describe('RevenueListComponent', () => {
  let fixture: ComponentFixture<RevenueListComponent>;
  let http: HttpTestingController;
  const page = () => fixture.nativeElement as HTMLElement;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [RevenueListComponent],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: SocialAuthService, useValue: { signOut: () => Promise.resolve() } },
      ],
    }).compileComponents();
    fixture = TestBed.createComponent(RevenueListComponent);
    http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
  });
  afterEach(() => vi.restoreAllMocks());

  const list = (offset: string) => http.expectOne((r) => r.url === '/api/revenues' && r.params.get('offset') === offset);
  async function render() {
    await fixture.whenStable();
    fixture.detectChanges();
  }

  it('shows the revenues and loads the next page after them', async () => {
    list('0').flush({ items: [record('1'), record('2')], hasMore: true });
    await render();
    expect(page().textContent).toContain('Salary');
    expect(page().textContent?.replace(/\s/g, ' ')).toContain('45.000 ₫');

    page().querySelector<HTMLButtonElement>('.more')!.click();
    list('2').flush({ items: [record('3')], hasMore: false });
    await render();
    expect(page().querySelectorAll('tbody tr').length).toBe(3);
    expect(page().querySelector('.more')).toBeNull();
  });

  it('deletes only after a confirmation', async () => {
    list('0').flush({ items: [record('1'), record('2')], hasMore: false });
    await render();
    const confirm = vi.spyOn(window, 'confirm').mockReturnValue(false);
    page().querySelector<HTMLButtonElement>('.delete')!.click();
    http.expectNone((r) => r.method === 'DELETE');

    confirm.mockReturnValue(true);
    page().querySelector<HTMLButtonElement>('.delete')!.click();
    http.expectOne({ method: 'DELETE', url: '/api/revenues/1' }).flush(null);
    await render();
    expect(fixture.componentInstance.revenues.map((e) => e.id)).toEqual(['2']);
  });

  it('shows an empty state', async () => {
    list('0').flush({ items: [], hasMore: false });
    await render();
    expect(page().textContent).toContain('No revenues yet.');
  });
});
