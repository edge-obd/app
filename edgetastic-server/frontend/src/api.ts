async function answer<T>(res: Response): Promise<T> {
  if (res.ok) return res.json();
  const text = await res.text().catch(() => '');
  let why = text;
  try { why = JSON.parse(text).detail || text; } catch { /* not JSON */ }
  throw new Error(typeof why === 'string' && why ? why : `The server answered ${res.status}`);
}

export async function getJSON<T = any>(url: string): Promise<T> {
  return answer<T>(await fetch(url));
}

export async function uploadFile<T = any>(url: string, file: File): Promise<T> {
  const form = new FormData();
  form.append('file', file);
  return answer<T>(await fetch(url, { method: 'POST', body: form }));
}
