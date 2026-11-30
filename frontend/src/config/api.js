/**
 * Jersey4U Centralized API Base URL Configuration.
 * 
 * - In local development: defaults to 'http://localhost:8081'
 * - In production (Vercel / Render): uses VITE_API_BASE_URL environment variable
 */
export const API_BASE_URL = (import.meta.env.VITE_API_BASE_URL || 'http://localhost:8081').replace(/\/+$/, '');
