export class ApiError extends Error {
  constructor(status, code) {
    super(code);
    this.status = status;
  }
}

export function fail(status, code) { throw new ApiError(status, code); }

export function text(value, max, required = false) {
  if (typeof value !== 'string' || value.trim().length > max || (required && !value.trim())) fail(400, 'invalid_input');
  return value.trim();
}

export function integer(value, min, max) {
  if (!Number.isSafeInteger(value) || value < min || value > max) fail(400, 'invalid_input');
  return value;
}

export function flag(value) {
  if (typeof value !== 'boolean') fail(400, 'invalid_input');
  return Number(value);
}

export function page(url, max = 60) {
  return [integer(Number(url.searchParams.get('limit') ?? 20), 1, max),
    integer(Number(url.searchParams.get('offset') ?? 0), 0, 1_000_000)];
}

export function paged(rows, limit, offset) {
  return { items: rows.slice(0, limit), next: rows.length > limit ? offset + limit : null };
}
