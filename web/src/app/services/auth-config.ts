import { HttpClient } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { API_CONFIG } from '../config';

export interface AuthConfig {
  googleClientId: string | null;
}

/** Public sign-in settings from identity-service, loaded once. */
@Injectable({ providedIn: 'root' })
export class AuthConfigService {
  private config?: Promise<AuthConfig>;

  constructor(private http: HttpClient) {}

  load(): Promise<AuthConfig> {
    this.config ??= firstValueFrom(this.http.get<AuthConfig>(`${API_CONFIG.apiUrl}/auth/config`)).catch(
      () => ({ googleClientId: null }),
    );
    return this.config;
  }
}
