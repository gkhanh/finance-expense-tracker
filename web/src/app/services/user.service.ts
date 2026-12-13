import { HttpClient } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable } from 'rxjs';
import { API_CONFIG } from '../config';
import { UserProfile } from './auth';

@Injectable({ providedIn: 'root' })
export class UserService {
  private readonly api = API_CONFIG.apiUrl;

  constructor(private http: HttpClient) {}

  getCurrentUser(): Observable<UserProfile> {
    return this.http.get<UserProfile>(`${this.api}/users/me`);
  }

  uploadAvatar(file: File): Observable<UserProfile> {
    const form = new FormData();
    form.append('file', file);
    return this.http.put<UserProfile>(`${this.api}/users/me/avatar`, form);
  }

  removeAvatar(): Observable<void> {
    return this.http.delete<void>(`${this.api}/users/me/avatar`);
  }
}
