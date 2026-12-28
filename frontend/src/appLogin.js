// Google sign-in for the Android app. Google refuses it inside an app's web view, so the phone's browser does it and
// opens the app again with a one-time code (see AppHandoff on the server).
import { App as NativeApp } from '@capacitor/app';
import { Browser } from '@capacitor/browser';
import { Capacitor } from '@capacitor/core';
import { post } from './api';
import { isNative } from './native';

export const APP_LINK = 'com.ershein.app://login';
const KEY = 'ershein.appLogin';
const LIFE = 5 * 60_000;

/** False in the first version of the app, which can't open the browser: it has to be updated once. */
export const appCanSignIn = () => Capacitor.isPluginAvailable('Browser') && Capacitor.isPluginAvailable('App');

const hex = (bytes) => [...new Uint8Array(bytes)].map((b) => b.toString(16).padStart(2, '0')).join('');

export async function openGoogleInBrowser(lang) {
  const secret = hex(crypto.getRandomValues(new Uint8Array(32)));
  const challenge = hex(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(secret)));
  const { id } = await post('/api/auth/app/start', { challenge });
  localStorage.setItem(KEY, JSON.stringify({ id, secret, at: Date.now() }));
  await Browser.open({ url: `${window.location.origin}/app-login?id=${encodeURIComponent(id)}&lang=${lang}` });
}

let handler = null; // what is waiting for Google now: the button on screen, or the login
let fallback = null;
export const onAppCredential = (fn, { isFallback = false } = {}) => {
  if (isFallback) { fallback = fn; return () => { if (fallback === fn) fallback = null; }; }
  handler = fn;
  return () => { if (handler === fn) handler = null; };
};

async function back(url) {
  if (!url || !url.startsWith(APP_LINK)) return;
  let kept = null;
  try { kept = JSON.parse(localStorage.getItem(KEY)); } catch { /* nothing kept */ }
  const q = new URLSearchParams(url.slice(url.indexOf('?') + 1));
  // Only the sign-in this app started counts; a link from anywhere else is ignored.
  if (!kept || kept.id !== q.get('id') || Date.now() - kept.at > LIFE) return;
  localStorage.removeItem(KEY);
  Browser.close().catch(() => {});
  const to = handler || fallback;
  try {
    const { credential } = await post('/api/auth/app/finish', { id: kept.id, code: q.get('code'), secret: kept.secret });
    await to?.(credential, null);
  } catch (e) { to?.(null, e); }
}

/** Listens for the browser coming back. Call once, at start-up. */
export function listenForAppLogin() {
  if (!isNative() || !appCanSignIn()) return () => {};
  const h = NativeApp.addListener('appUrlOpen', (e) => back(e.url));
  // Android may have closed the app while the browser was open: then the link starts it.
  NativeApp.getLaunchUrl().then((r) => back(r?.url)).catch(() => {});
  return () => { h.then((x) => x.remove()); };
}
