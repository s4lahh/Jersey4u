/**
 * Jersey4U Centralized API Client & Base URL Configuration.
 *
 * - In local development: defaults to 'http://localhost:8081'
 * - In production (Vercel / Render): uses VITE_API_BASE_URL environment variable
 */
export const API_BASE_URL = (import.meta.env.VITE_API_BASE_URL || 'http://localhost:8081').replace(/\/+$/, '');

const TRANSIENT_STATUS_CODES = new Set([502, 503, 504]);

function delay(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

function parseJsonSafely(text) {
  if (!text) return null;
  try {
    return JSON.parse(text);
  } catch {
    return null;
  }
}

/**
 * Fetches an API endpoint with timeout handling, transient retry (cold starts),
 * and safe JSON error extraction so HTML gateway pages never throw raw JSON parse errors.
 */
export async function apiFetch(path, options = {}, config = {}) {
  const { timeoutMs = 45000, retries = 1 } = config;
  const url = path.startsWith('http') ? path : `${API_BASE_URL}${path}`;

  let lastError = null;

  for (let attempt = 0; attempt <= retries; attempt++) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);

    try {
      const response = await fetch(url, {
        ...options,
        signal: options.signal || controller.signal
      });
      clearTimeout(timer);

      const rawText = await response.text();
      const data = parseJsonSafely(rawText);

      if (TRANSIENT_STATUS_CODES.has(response.status) && attempt < retries) {
        await delay(1500);
        continue;
      }

      if (!response.ok) {
        const message =
          data?.message ||
          (TRANSIENT_STATUS_CODES.has(response.status)
            ? 'Our store server is waking up. Please try again in a few seconds.'
            : `Request could not be completed (${response.status}).`);
        const error = new Error(message);
        error.status = response.status;
        error.data = data;
        throw error;
      }

      return data;
    } catch (err) {
      clearTimeout(timer);
      if (err.name === 'AbortError') {
        lastError = new Error('The request took too long. Please try again.');
      } else {
        lastError = err;
      }

      const isNetworkFailure = !err.status;
      if (isNetworkFailure && attempt < retries) {
        await delay(1500);
        continue;
      }
      throw lastError;
    }
  }

  throw lastError || new Error('Unable to complete request. Please try again.');
}
