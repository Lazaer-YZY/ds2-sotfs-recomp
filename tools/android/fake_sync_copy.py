"""Writes a save sync copy (SaveSync.java's layout) from a local save folder, as another device would.

Usage: python -I tools/android/fake_sync_copy.py <save folder holding <xuid>/465307E4> <out folder> <device name> [--corrupt]
The out folder gets "DS2 save sync/<xuid>/465307E4/..." and "DS2 sync.txt"; push it into the device's sync folder to
test taking a save from another device (--corrupt: one checksum is wrong, as a copy still syncing).
"""
import hashlib, os, shutil, sys, time, uuid

src, out, name = sys.argv[1], sys.argv[2], sys.argv[3]
corrupt = '--corrupt' in sys.argv
dest = os.path.join(out, 'DS2 save sync')
shutil.rmtree(dest, ignore_errors=True)
lines, times, files, total, newest = [], [], 0, 0, 0
for profile in sorted(os.listdir(src)):
    save = os.path.join(src, profile, '465307E4')
    if not os.path.isdir(os.path.join(save, '00000001')):
        continue
    for root, dirs, names in os.walk(save):
        dirs[:] = sorted(d for d in dirs if not (root == save and d == '00000002'))
        rel_root = os.path.relpath(root, src).replace(os.sep, '/')
        times.append('time=%d %s' % (int(os.path.getmtime(root) * 1000), rel_root))
        for n in sorted(names):
            p = os.path.join(root, n)
            rel = rel_root + '/' + n
            data = open(p, 'rb').read()
            os.makedirs(os.path.join(dest, rel_root), exist_ok=True)
            open(os.path.join(dest, rel), 'wb').write(data)
            md5 = hashlib.md5(data).hexdigest()
            if corrupt and files == 0:
                md5 = '0' * 32
            lines.append('file=%d %s %s' % (len(data), md5, rel))
            mt = int(os.path.getmtime(p) * 1000)
            times.append('time=%d %s' % (mt, rel))
            files += 1
            total += len(data)
            newest = max(newest, mt)
text = ('Dark Souls II (Android port): the synced save (test copy).\nid=%s\ndevice=%s\ndevice_name=%s\nsaved=%d\n'
        'files=%d\nbytes=%d\n' % (uuid.uuid4(), 'test-' + name, name, newest or int(time.time() * 1000), files, total)
        + '\n'.join(lines) + '\n' + '\n'.join(times) + '\n')
open(os.path.join(dest, 'DS2 sync.txt'), 'w', encoding='utf-8', newline='').write(text)
print('%s: %d files, %d bytes%s' % (dest, files, total, ' (one checksum wrong)' if corrupt else ''))
