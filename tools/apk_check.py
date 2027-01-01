"""apk_check.py <apk>: is this the public APK, with no game code or game files and nothing that
names this PC? Looks inside the APK itself, whatever built it. Exit code 1 if not."""
import glob
import hashlib
import io
import os
import re
import sys
import zipfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import release  # noqa: E402

USER = os.path.basename(os.path.expanduser('~')).encode()
PC = re.compile(rb'Users[\\/]+' + re.escape(USER) + rb'|[A-Z]:[\\/]+Final Fantasy|SteamLibrary', re.I)
OPEN = re.compile(r'toolchain\.zip!(?:lib|py|clang|sysroot)/|!ffx/libvpx\.a$|/libexe_\w+\.so$|/libSDL2\.so$')
# This exact file only: TurnipZ 0.5.0's driver. It shares the CRC-32 table (1024 bytes) with FFX-2.exe and a
# plain run of counting numbers (145 bytes) with fmodex.dll, looked at on 31 December 2026; nothing else.
KNOWN = {'c8cc73a2ab7258571efe90fc347e3c1928ad87141d00dd33175e1aef43795308'}
LIFTED = re.compile(rb'\0_?(?:x87[lv]|share|sub)_[0-9A-F]{8}\0')
C = re.compile(rb'(?m)^L_[0-9A-F]{8}:|^(?:static )?void (?:sub|share|x87[lv])_[0-9A-F]{8}\w*\(void\) \{ *\r?$')


def pieces(folder):
    """Bits of the user's own game files, to look for: 32 bytes every 4 KB of each exe and DLL."""
    out = {}
    for n in list(release.EXES.values()) + release.LIBS:
        p = os.path.join(folder, n)
        if os.path.isfile(p):
            d = open(p, 'rb').read()
            for i in range(0x1000, len(d) - 32, 4096):
                b = d[i:i + 32]
                if len(set(b)) > 12:
                    out[b] = n
    return out


def windows(data):
    return (data[i:i + 32] for i in range(len(data) - 31))


def main(apk):
    bad, n = [], 0
    game = {}
    for _, folder, _ in release.find_copies():
        game.update(pieces(folder))
    hashes = {w['sha256'] for r in release.load()[1].values() for w in r['files'].values()}

    def look(name, data):
        nonlocal n
        n += 1
        if hashlib.sha256(data).hexdigest() in hashes or data[:2] == b'MZ':
            bad.append(f'{name}: a game program')
        if re.search(r'(^|/)(libffx2?\.so|x87local\.inc|.*\.(vbf|spv|dds|exe|dll))$', name, re.I):
            bad.append(f'{name}: should not be here')
        if PC.search(data):
            bad.append(f'{name}: names a folder of this PC: {PC.search(data)[0]!r}')
        if data[:4] == b'\x7fELF' and len(LIFTED.findall(data)) > 40 or C.search(data) and not name.endswith('.py'):
            bad.append(f'{name}: holds lifted code')
        if name.endswith(('.zip', '.apk', '.jar')) or data[:4] == b'PK\3\4':
            with zipfile.ZipFile(io.BytesIO(data)) as z:
                for i in z.infolist():
                    look(f'{name}!{i.filename}', z.read(i))
        elif game and len(data) > 32:
            # At every offset. Not in the open source programs and libraries, packed as their makers
            # built them: the game holds zlib and libvpx too, so their tables are in both.
            if not OPEN.search(name) and hashlib.sha256(data).hexdigest() not in KNOWN:
                hit = next((b for b in windows(data) if b in game), None)
                if hit:
                    bad.append(f'{name}: bytes of {game[hit]}')
    look(os.path.basename(apk), open(apk, 'rb').read())
    for b in bad:
        print('NOT SHAREABLE', b)
    print(f'{n} files looked at, {len(game)} pieces of the game looked for, {len(bad)} problems')
    return 1 if bad else 0


if __name__ == '__main__':
    sys.exit(main(sys.argv[1]))
