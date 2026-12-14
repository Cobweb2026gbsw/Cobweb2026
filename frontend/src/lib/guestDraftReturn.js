import {draftContext} from './problemDraftCache.js';
import {FILE_NAMES, sourceBytes} from './problemModel.js';
import {loginReturnPath} from './loginReturn.js';

const key = 'cobweb.guest-draft-return.v1';
const maxAge = 30 * 60000;
const maxBytes = 2 * 1024 * 1024;

// Keep the snapshot in this tab. Neither source code nor credentials enter a URL.
export function markGuestDraft({from, problem, language, panel, codes}) {
  const path = loginReturnPath(from);
  if (!path) return null;
  try {
    if (Object.values(codes).some(code => typeof code !== 'string' || sourceBytes(code) > 65536)) return null;
    const token = crypto.randomUUID(), url = new URL(path, 'https://cobweb.invalid');
    const snapshot = Object.fromEntries(Object.entries(codes).filter(([id]) => problem.languages.includes(id)));
    const entry = {token, number: String(problem.problem_number), context: draftContext(problem),
      language, panel: panel === 'code' ? 'code' : 'statement', codes: snapshot, time: Date.now()};
    const encoded = JSON.stringify(entry);
    if (sourceBytes(encoded) > maxBytes) return null;
    window.sessionStorage.setItem(key, encoded);
    url.searchParams.set('guestDraft', token);
    return url.pathname + url.search + url.hash;
  } catch { return null; }
}

export function returningGuestDraft(search, problem, owner) {
  const token = new URLSearchParams(search).get('guestDraft');
  if (!token || !problem || !/^user:[1-9][0-9]{0,18}$/.test(owner)) return null;
  try {
    const raw = window.sessionStorage.getItem(key);
    if (!raw || sourceBytes(raw) > maxBytes) return null;
    const entry = JSON.parse(raw), age = Date.now() - entry?.time;
    if (entry?.token !== token || entry.number !== String(problem.problem_number)
        || entry.context !== draftContext(problem) || !Number.isFinite(age) || age < 0 || age >= maxAge
        || (entry.owner && entry.owner !== owner) || !entry.codes || typeof entry.codes !== 'object'
        || Array.isArray(entry.codes)) return null;
    const codes = Object.fromEntries(Object.entries(entry.codes).filter(([id, code]) =>
      Object.hasOwn(FILE_NAMES, id) && problem.languages?.includes(id) && typeof code === 'string' && sourceBytes(code) <= 65536));
    window.sessionStorage.setItem(key, JSON.stringify({...entry, owner}));
    return {codes, language: problem.languages?.includes(entry.language) ? entry.language : problem.languages?.[0],
      panel: entry.panel === 'code' ? 'code' : 'statement'};
  } catch { return null; }
}

export function finishGuestDraftReturn() {
  try { window.sessionStorage.removeItem(key); } catch { /* Storage unavailable. */ }
}
