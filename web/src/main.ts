import { bootstrapApplication } from '@angular/platform-browser';
import { appConfig } from './app/app.config';
import { App } from './app/app';

bootstrapApplication(App, appConfig).catch((err) => {
  console.error(err);
  // textContent, not innerHTML: an error message must never be interpreted as HTML.
  const message = document.createElement('pre');
  message.style.cssText = 'color: #f87171; padding: 20px; white-space: pre-wrap;';
  message.textContent = 'The application failed to start. Please reload the page.';
  document.body.replaceChildren(message);
});
