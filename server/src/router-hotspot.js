import { randomUUID } from 'node:crypto';
import { callRouter, readRouter } from './router-read.js';

export const hotspotPages = ['login.html', 'status.html', 'logout.html'];
const operations = new Set();

async function findFile(target, path) {
  const rows = await readRouter(target, '/file?name=' + encodeURIComponent(path));
  const file = rows.find((entry) => entry.name === path);
  if (!file) return null;
  if (!/^\*[a-f0-9]+$/i.test(file['.id'])) throw new Error('Invalid RouterOS file ID');
  return encodeURIComponent(file['.id']);
}

async function readFile(target, path) {
  const id = await findFile(target, path);
  if (!id) return null;
  const entry = await callRouter(target, '/file/' + id);
  if (typeof entry?.contents !== 'string') throw new Error('RouterOS file content unavailable');
  return entry.contents;
}

async function writeFile(target, path, contents) {
  const id = await findFile(target, path);
  if (id) await callRouter(target, '/file/' + id, 'PATCH', { contents });
  else await callRouter(target, '/file', 'PUT', { name: path, type: 'file', contents });
  if (await readFile(target, path) !== contents) throw new Error('RouterOS did not confirm file contents');
}

async function hotspotDirectory(target) {
  const [servers, profiles] = await Promise.all([
    readRouter(target, '/ip/hotspot?.proplist=disabled,profile'),
    readRouter(target, '/ip/hotspot/profile?.proplist=name,html-directory,html-directory-override'),
  ]);
  const directories = new Set();
  for (const server of servers) {
    if (server.disabled === true || server.disabled === 'true') continue;
    const profile = profiles.find((row) => row.name === (server.profile || 'default'));
    if (!profile) return null;
    const directory = (profile['html-directory-override'] || profile['html-directory'] || 'hotspot').replace(/\/+$/, '');
    if (!directory || directory.startsWith('/') || directory.split('/').some((part) => !part || part === '.' || part === '..')) return null;
    directories.add(directory);
  }
  return directories.size === 1 ? [...directories][0] : null;
}

export async function changeHotspotPages(target, pages, restoreId) {
  const key = JSON.stringify([target.host, target.port]);
  if (operations.has(key)) return { status: 409, error: 'hotspot operation already running' };
  operations.add(key);
  try {
    const directory = await hotspotDirectory(target);
    if (!directory) return { status: 409, error: 'one active hotspot directory is required' };
    const updates = new Map();
    if (restoreId) {
      for (const name of hotspotPages) {
        const old = await readFile(target, directory + '/' + name + '.' + restoreId + '.bak');
        if (old !== null) updates.set(name, old);
      }
      if (!updates.size) return { status: 404, error: 'backup not found' };
    } else {
      for (const name of hotspotPages) updates.set(name, pages[name]);
    }

    const backup = randomUUID();
    let backupId = null;
    // Complete and verify every required backup before replacing any live page.
    for (const name of updates.keys()) {
      const path = directory + '/' + name;
      const previous = await readFile(target, path);
      if (previous !== null) {
        await writeFile(target, path + '.' + backup + '.bak', previous);
        backupId = backup;
      }
    }

    for (const [name, contents] of updates) {
      try {
        await writeFile(target, directory + '/' + name, contents);
      } catch {
        return { status: 502, error: 'page update could not be verified', page: name, backupId };
      }
    }
    return { status: 200, backupId };
  } finally {
    operations.delete(key);
  }
}
