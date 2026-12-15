import { HttpClient, HttpHeaders, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { API_CONFIG } from '../config';

/** Amounts are whole đồng (VND has no minor unit), as the API sends them. */
export interface Account {
  id: string;
  currency: string;
  balance: number;
  status: 'ACTIVE' | 'FROZEN' | 'CLOSED';
}

export interface Transaction {
  id: string;
  entryId: string;
  type: 'P2P_TRANSFER' | 'SANDBOX_TOP_UP' | string;
  referenceId: string;
  /** Positive = money in, negative = money out. */
  amount: number;
  balanceAfter: number;
  currency: string;
  description: string;
  createdAt: string;
}

export interface TransactionPage {
  items: Transaction[];
  /** Pass back to get the next (older) page; null on the last page. */
  nextCursor: string | null;
}

export interface TransferRequest {
  toUsername: string;
  amount: number;
  currency: 'VND';
  note?: string;
}

export interface Transfer {
  id: string;
  direction: 'SENT' | 'RECEIVED';
  fromUsername: string;
  toUsername: string;
  amount: number;
  currency: string;
  note: string | null;
  status: string;
  createdAt: string;
  balanceAfter: number | null;
}

export interface SandboxInfo {
  enabled: boolean;
  maxTopUp: number;
  currency: string;
}

/** The customer's own account number at the partner bank: money sent there tops up the wallet. */
export interface DepositAccount {
  accountNumber: string;
  bankName: string;
}

export interface WithdrawalRequest {
  amount: number;
  beneficiaryAccount: string;
  beneficiaryName: string;
}

export type WithdrawalStatus = 'REQUESTED' | 'SENT' | 'COMPLETED' | 'FAILED';

export interface Withdrawal {
  id: string;
  status: WithdrawalStatus;
  amount: number;
  currency: string;
  beneficiaryAccount: string;
  beneficiaryName: string;
  failureReason: string | null;
  createdAt: string;
  updatedAt: string;
  /** Wallet balance right after the money was reserved; only in the answer to the request. */
  balance: number | null;
}

/** banking-core's API: wallet, statement, transfers and the demo top-up. */
@Injectable({ providedIn: 'root' })
export class BankingService {
  private readonly http = inject(HttpClient);
  private readonly api = API_CONFIG.apiUrl;

  account(): Observable<Account> {
    return this.http.get<Account>(`${this.api}/accounts/me`);
  }

  transactions(limit = 20, cursor: string | null = null): Observable<TransactionPage> {
    let params = new HttpParams().set('limit', limit);
    if (cursor) {
      params = params.set('cursor', cursor);
    }
    return this.http.get<TransactionPage>(`${this.api}/transactions`, { params });
  }

  /**
   * The caller owns the key: it must send the same key when it retries the same transfer
   * (lost response, double click), so the server moves the money once.
   */
  transfer(request: TransferRequest, idempotencyKey: string): Observable<Transfer> {
    return this.http.post<Transfer>(`${this.api}/transfers`, request, { headers: this.idempotent(idempotencyKey) });
  }

  sandbox(): Observable<SandboxInfo> {
    return this.http.get<SandboxInfo>(`${this.api}/sandbox`);
  }

  topUp(amount: number, idempotencyKey: string): Observable<{ id: string; amount: number; balance: number }> {
    return this.http.post<{ id: string; amount: number; balance: number }>(
      `${this.api}/sandbox/top-up`, { amount }, { headers: this.idempotent(idempotencyKey) });
  }

  depositAccount(): Observable<DepositAccount> {
    return this.http.get<DepositAccount>(`${this.api}/deposits/account`);
  }

  /** Sandbox: the bank simulator sends a transfer to our account number; the wallet is credited by its webhook. */
  sandboxBankTransfer(amount: number): Observable<{ bankTransactionId: string; accountNumber: string; amount: number }> {
    return this.http.post<{ bankTransactionId: string; accountNumber: string; amount: number }>(
      `${this.api}/sandbox/bank-transfer`, { amount });
  }

  /** Same rule as transfers: the same key for every retry of one withdrawal, including after step-up. */
  withdraw(request: WithdrawalRequest, idempotencyKey: string): Observable<Withdrawal> {
    return this.http.post<Withdrawal>(`${this.api}/withdrawals`, request, { headers: this.idempotent(idempotencyKey) });
  }

  withdrawals(): Observable<Withdrawal[]> {
    return this.http.get<Withdrawal[]>(`${this.api}/withdrawals`);
  }

  /** Final: the wallet takes no money any more, and the other services erase the user. */
  closeAccount(idempotencyKey: string): Observable<{ status: string; closedAt: string }> {
    return this.http.post<{ status: string; closedAt: string }>(
      `${this.api}/accounts/me/closure`, {}, { headers: this.idempotent(idempotencyKey) });
  }

  private idempotent(key: string): HttpHeaders {
    return new HttpHeaders({ 'Idempotency-Key': key });
  }
}

/**
 * A random UUID v4. crypto.randomUUID() exists only on HTTPS or localhost, so build it from
 * crypto.getRandomValues(), which works everywhere.
 */
export function newIdempotencyKey(): string {
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  bytes[6] = (bytes[6] & 0x0f) | 0x40;
  bytes[8] = (bytes[8] & 0x3f) | 0x80;
  const hex = Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}

const VND = new Intl.NumberFormat('vi-VN', { style: 'currency', currency: 'VND' });

/** 1234567 → "1.234.567 ₫". */
export function formatVnd(amount: number): string {
  return VND.format(amount);
}
