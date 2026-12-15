import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { API_CONFIG } from '../config';

export type IssueStatus = 'OPEN' | 'RESOLVED';
export type CustomerStatus = 'ACTIVE' | 'FROZEN' | 'CLOSED';

export interface ReconRun {
  businessDate: string;
  bankLines: number;
  ledgerEntries: number;
  bankNet: number;
  ledgerNet: number;
  differences: number;
  finishedAt: string;
}

export interface ReconIssue {
  id: string;
  businessDate: string;
  kind: 'MISSING_IN_LEDGER' | 'MISSING_AT_BANK' | 'AMOUNT_MISMATCH' | 'UNMATCHED_DEPOSIT';
  bankAmount: number | null;
  ledgerAmount: number | null;
  details: string;
  occurredAt: string;
  status: IssueStatus;
  resolution: string | null;
  resolvedBy: string | null;
}

export interface OpenWithdrawal {
  id: string;
  amount: number;
  status: string;
  attempts: number;
  createdAt: string;
}

export interface CustomerView {
  id: string;
  username: string;
  status: CustomerStatus;
  balance: number;
}

export interface AdminAction {
  id: string;
  adminUsername: string;
  action: string;
  target: string;
  details: string;
  createdAt: string;
}

export interface AuditEntry {
  id: number;
  username: string | null;
  event: string;
  ip: string | null;
  details: string | null;
  createdAt: string;
}

/** The staff API. The server checks the role on every call; hiding a page here is only convenience. */
@Injectable({ providedIn: 'root' })
export class AdminService {
  private readonly http = inject(HttpClient);
  private readonly api = `${API_CONFIG.apiUrl}/admin`;

  runs(): Observable<ReconRun[]> {
    return this.http.get<ReconRun[]>(`${this.api}/recon/runs`);
  }

  /** @param day as YYYY-MM-DD */
  reconcile(day: string): Observable<ReconRun> {
    return this.http.put<ReconRun>(`${this.api}/recon/runs/${day}`, {});
  }

  issues(status: IssueStatus): Observable<ReconIssue[]> {
    return this.http.get<ReconIssue[]>(`${this.api}/recon/issues`, { params: { status } });
  }

  resolve(issueId: string, note: string): Observable<ReconIssue> {
    return this.http.put<ReconIssue>(`${this.api}/recon/issues/${issueId}/resolution`, { note });
  }

  withdrawalsNeedingAttention(): Observable<OpenWithdrawal[]> {
    return this.http.get<OpenWithdrawal[]>(`${this.api}/withdrawals/attention`);
  }

  customer(username: string): Observable<CustomerView> {
    return this.http.get<CustomerView>(`${this.api}/customers`, { params: { username } });
  }

  setStatus(customerId: string, status: CustomerStatus, reason: string): Observable<CustomerView> {
    return this.http.put<CustomerView>(`${this.api}/customers/${customerId}/status`, { status, reason });
  }

  actions(): Observable<AdminAction[]> {
    return this.http.get<AdminAction[]>(`${this.api}/actions`);
  }

  auditLog(username: string, before: number | null = null): Observable<AuditEntry[]> {
    let params = new HttpParams().set('limit', 50);
    if (username) {
      params = params.set('username', username);
    }
    if (before !== null) {
      params = params.set('before', before);
    }
    return this.http.get<AuditEntry[]>(`${this.api}/audit-log`, { params });
  }
}
