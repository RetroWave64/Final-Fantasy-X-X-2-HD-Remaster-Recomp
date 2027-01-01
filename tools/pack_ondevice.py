"""Pack what the public APK builds the game with (no game code in it).

Usage: python tools/pack_ondevice.py      (with a Python that has capstone and pefile, as lift.py)
Env: as build_android.py; TERMUX: a folder with deb/ and root/, the pinned Termux packages of
     re2-recomp's tools/pack_ondevice.py (default: that project's build/termux).

Writes build/ondevice/:
  jniLibs/arm64-v8a/  libSDL2.so and clang, lld and Python, named lib*.so so that Android installs
                      them where an app may run programs
  assets/toolchain.zip       the rest, unpacked by the app once
  assets/toolchain.version   its hash; a new one is unpacked again
  assets/convert.version     the hash of what the game's objects are made from: the app keeps them
                             while it stays the same, and a new runtime alone only links again
Ends with a check of everything packed: nothing from gen/, no lifted function, no name or folder
of this PC.
"""
import glob
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import zipfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import build_android as ba  # noqa: E402
import build_native        # noqa: E402
import release              # noqa: E402

HERE = ba.HERE
OUT = os.path.join(HERE, 'build', 'ondevice')
TERMUX = os.environ.get('TERMUX') or os.path.expanduser('~/Projects/re2-recomp/build/termux')
NDK_TC = os.path.join(ba.NDK, 'toolchains', 'llvm', 'prebuilt', 'windows-x86_64')
LIBS = ['libLLVM.so', 'libclang-cpp.so', 'libc++_shared.so', 'libffi.so', 'libz.so.1', 'libzstd.so.1',
        'libxml2.so.16', 'libiconv.so', 'liblzma.so.5', 'libpython3.14.so', 'libandroid-support.so',
        'libcapstone.so', 'libbz2.so.1.0', 'libexpat.so.1']
PROGRAMS = {'libexe_clang.so': 'bin/clang-21', 'libexe_lld.so': 'bin/lld', 'libexe_python.so': 'bin/python3.14'}
STDLIB_DROP = {'test', 'idlelib', 'tkinter', 'turtledemo', 'ensurepip', 'pydoc_data', '__pycache__',
               'site-packages', 'config-3.14-aarch64-linux-android'}
STUBS = ['crtbegin_so.o', 'crtend_so.o', 'libc.so', 'libm.so', 'libdl.so', 'liblog.so', 'libandroid.so']
TOOLS = ['ondevice_build.py', 'lift.py', 'lift_magic.py', 'x87local.py', 'compact.py', 'buildflags.py', 'release.py']


def licences(usr, pcrecomp):
    """assets/licenses.txt: the licence of everything open source in the APK, as its makers wrote it."""
    import capstone
    import pefile
    site, dt = os.path.dirname(pefile.__file__), ba.DEV_TOOLS
    parts = [('pcrecomp (the converter and part of the runtime)', [os.path.join(pcrecomp, 'LICENSE'), os.path.join(pcrecomp, 'NOTICE')]),
             ('SDL2', [os.path.join(ba.SDL2_SRC, 'LICENSE.txt')])]
    parts += [(n, [os.path.join(HERE, 'third_party', n, f)]) for n, f in (('libvpx', 'LICENSE'), ('ogg', 'COPYING'), ('vorbis', 'COPYING'))]
    parts += [('pefile', glob.glob(os.path.join(site, 'pefile-*.dist-info', '**', 'LICENSE*'), recursive=True)),
              ('Android NDK (headers and link files)', [os.path.join(ba.NDK, 'NOTICE')])]
    # the Java libraries (android/app/build.gradle.kts, and what they bring): texts in tools/licenses, from their projects
    lt = os.path.join(HERE, 'tools', 'licenses')
    parts += [(n, [os.path.join(lt, f) for f in fs]) for n, fs in (
        ('ffx-rust (the 60 fps test: how effects are shown again, runtime/host/ffx_effects.c)', ['ffx-rust.txt']),
        ('JavaSteam 1.8.0 (signing in to Steam, achievements)', ['javasteam.txt']),
        ('Protocol Buffers for Java 4.31.1', ['protobuf.txt']),
        ('Bouncy Castle 1.77', ['bouncycastle.txt']),
        ('SLF4J 2.0.17', ['slf4j.txt']),
        ('Under the Apache License 2.0, below: ZXing core 3.5.3; Kotlin standard library 2.2.21; kotlinx coroutines 1.10.2, io 0.8.0 and '
         'serialization 1.9.0; Ktor 3.3.3; OkHttp 5.3.2; Okio 3.16.4; Apache Commons Lang 3.20.0; AndroidX annotation, startup and tracing; '
         'JetBrains annotations 23.0.0', ['kotlin-notice.txt', 'commons-lang3-notice.txt', 'apache-2.0.txt']))]
    if os.path.isfile(os.path.join(os.environ.get('TEST_LIBS') or '.', 'libturnipz.so')):
        parts += [('TurnipZ 0.5.0 by Charlie Sanz, a modified Mesa (the Turnip graphics driver)', [os.path.join(lt, 'turnipz.txt')]),
                  ('libadrenotools and liblinkernsbypass (opening that driver)', [os.path.join(lt, 'libadrenotools.txt')])]
    doc = os.path.join(usr, 'share', 'doc')
    for n in ('libllvm', 'python', 'capstone', 'libc++', 'zlib', 'zstd', 'libxml2', 'libiconv', 'liblzma', 'xz', 'libffi', 'libbz2', 'libexpat',
              'libandroid-support'):
        parts.append((n + ' (package built by the Termux project)', [os.path.join(b, f) for b, _, fs in os.walk(os.path.join(doc, n)) for f in sorted(fs)
                                                                    if re.match(r'(?i)(copyright|licen[sc]e|copying)', f)]))
    lz = os.path.join(doc, 'liblzma')
    same = {'LGPL-2.1.txt': os.path.join(lz, 'COPYING.LGPLv2.1'), 'GPL-2.0.txt': os.path.join(lz, 'COPYING.GPLv2'),
            'GPL-3.0.txt': os.path.join(lz, 'COPYING.GPLv3'), 'NCSA.txt': os.path.join(doc, 'libllvm', 'LICENSE.TXT')}
    out, none = ['This app holds these open source works. The packages from the Termux project are unmodified; their source and build',
                 'scripts are at https://github.com/termux/termux-packages', ''], []
    out += ['PublicSuffixDatabase.list comes with OkHttp: the Public Suffix List, https://publicsuffix.org/list/, under the Mozilla Public License 2.0,',
            'https://mozilla.org/MPL/2.0/.', '']
    stb = open(os.path.join(dt, 'stb', 'stb_truetype.h'), encoding='utf-8', errors='replace').read()
    out += ['=' * 90, 'stb_truetype', '=' * 90, '', stb[stb.rindex('This software is available under 2 licenses'):].replace('*/', '').strip(), '']
    for name, paths in parts:
        # Termux links a standard licence to a package this APK does not need; the same texts are in others
        paths = [same.get(os.path.basename(os.readlink(p)), p) if os.path.islink(p) and not os.path.isfile(p) else p for p in paths]
        paths = [p for p in paths if os.path.isfile(p)]
        if not paths:
            none.append(name)
        out += ['=' * 90, name, '=' * 90, ''] + [open(p, encoding='utf-8', errors='replace').read().replace('\r\n', '\n') for p in paths]
    return '\n'.join(out), none


def known_covers():
    """Every function of the game that the runtime names must be in tools/seeds/<revision>/known_*.txt:
    the fast converter leaves out flags that only the runtime would read (tools/native/known.py)."""
    rev = release.built_revision()
    num = re.compile(r'(?:\bsub_|\bffx_hook_|0[xX])([0-9A-Fa-f]{6,8})\b')
    import lift
    known, used = set(), set()
    for g in ('ffx', 'ffx2'):
        own = {int(l, 16) for l in open(os.path.join(HERE, 'tools', 'seeds', rev, f'known_{g}.txt')) if l.strip()}
        known |= own
        if set(lift.HOOKS[rev][g]) - own:
            sys.exit(f'known_{g}.txt misses hooked functions: ' + ' '.join('%08X' % v for v in sorted(set(lift.HOOKS[rev][g]) - own)))
    for d in ('runtime/host',):
        for base, _, names in os.walk(os.path.join(HERE, *d.split('/'))):
            for n in names:
                if n.endswith(('.c', '.h')):
                    used |= {int(m[1], 16) for m in num.finditer(open(os.path.join(base, n), encoding='latin-1').read())}
    text_end = 0x00B00000                                  # past both exes' code: the rest is data
    gone = sorted(v for v in used - known if 0x401000 <= v < text_end)
    if gone:
        sys.exit('the runtime names functions missing in known_*.txt: ' + ' '.join('%08X' % v for v in gone))


def main():
    usr = os.path.join(TERMUX, 'root', 'data', 'data', 'com.termux', 'files', 'usr')
    if not os.path.isdir(usr):
        sys.exit(f'no Termux packages in {TERMUX} (see TERMUX above)')
    pcrecomp = subprocess.run([ba.bash(), os.path.join(HERE, 'tools', 'pcrecomp.sh')], check=True,
                              capture_output=True, text=True).stdout.strip().splitlines()[-1]
    os.makedirs(ba.OUT, exist_ok=True)
    sdl = ba.sdl2(share=True)
    rt = ba.runtime(sdl, pcrecomp, share=True)

    jni, assets = os.path.join(OUT, 'jniLibs', 'arm64-v8a'), os.path.join(OUT, 'assets')
    shutil.rmtree(OUT, ignore_errors=True)
    os.makedirs(jni)
    os.makedirs(assets)
    shutil.copy(os.path.join(sdl, 'libSDL2.so'), jni)
    for name, src in PROGRAMS.items():
        shutil.copy(os.path.join(usr, src), os.path.join(jni, name))

    own = dict(zip(('libexe_convert.so', 'libexe_pool.so'), build_native.build(TERMUX)))
    for name, src in own.items():
        shutil.copy(src, os.path.join(jni, name))

    extra = os.environ.get('TEST_LIBS')                      # test builds only: a folder of more libraries
    if extra:
        for name in sorted(os.listdir(extra)):
            shutil.copy(os.path.join(extra, name), jni)

    files = {}                                              # path in the zip: path here, or bytes

    def tree(dst, src, drop=(), only=None):
        for base, dirs, names in os.walk(src):
            dirs[:] = [d for d in dirs if d not in drop]
            for n in names:
                if only is None or n.endswith(only):
                    p = os.path.join(base, n)
                    files[dst + '/' + os.path.relpath(p, src).replace('\\', '/')] = p

    for lib in LIBS:
        files['lib/' + lib] = os.path.realpath(os.path.join(usr, 'lib', lib))
    res = os.path.join(NDK_TC, 'lib', 'clang', '21')
    tree('clang/include', os.path.join(res, 'include'))
    for n in ('libclang_rt.builtins-aarch64-android.a', 'aarch64/libunwind.a'):
        files['clang/lib/linux/' + n] = os.path.join(res, 'lib', 'linux', *n.split('/'))
    tree('sysroot/usr/include', os.path.join(NDK_TC, 'sysroot', 'usr', 'include'))
    for s in STUBS:
        files['sysroot/lib/' + s] = os.path.join(NDK_TC, 'sysroot', 'usr', 'lib', 'aarch64-linux-android', str(ba.API), s)
    tree('py/lib/python3.14', os.path.join(usr, 'lib', 'python3.14'), STDLIB_DROP)
    import capstone
    import ordlookup
    import pefile
    site = 'py/lib/python3.14/site-packages/'
    tree(site + 'capstone', os.path.dirname(capstone.__file__), {'lib', '__pycache__', 'include'})
    tree(site + 'ordlookup', os.path.dirname(ordlookup.__file__), {'__pycache__'})
    files[site + 'pefile.py'] = pefile.__file__
    tree('pcrecomp/tools', os.path.join(pcrecomp, 'tools'), {'__pycache__', 'assets', 'ghidra', 'ida', 'macho', 'msvceh_probe'}, '.py')
    tree('ffx/inc/compat', os.path.join(HERE, 'runtime', 'compat'), only='.h')
    for d in ('recomp32', 'win32hle'):
        tree('ffx/inc/' + d, os.path.join(pcrecomp, 'runtime', d), only='.h')
    files['ffx/inc/lean/recomp_types.h'] = os.path.join(HERE, 'tools', 'native', 'lean_types.h')
    for n in ('prelude.c', 'passes.txt'):
        files['ffx/native/' + n] = os.path.join(HERE, 'tools', 'native', n)
    known_covers()
    for n in TOOLS:
        files['ffx/tools/' + n] = os.path.join(HERE, 'tools', n)
    for d in ('releases', 'seeds'):
        tree('ffx/tools/' + d, os.path.join(HERE, 'tools', d))
    files['ffx/built.json'] = (json.dumps({'revision': release.built_revision()}) + '\n').encode()

    # the runtime: a change to it only links the game again
    late = {}
    files, late = late, files                               # tree() and the lines below fill `files`
    tree('ffx/runtime/host', os.path.join(HERE, 'runtime', 'host'), only='.h')
    files['ffx/runtime/host/ffx_x87local.c'] = os.path.join(HERE, 'runtime', 'host', 'ffx_x87local.c')
    files['ffx/inc/tables/ffx_releases.h'] = os.path.join(release.TABLES, 'ffx_releases.h')
    files['ffx/libvpx.a'] = os.path.join(HERE, 'build', 'vpx-arm64', 'libvpx.a')
    for o in rt:
        files['ffx/rt/' + os.path.basename(o)] = o
    files, late = late, files

    text, none = licences(usr, pcrecomp)
    if none:
        sys.exit('no licence text found for: ' + ', '.join(none))
    with open(os.path.join(assets, 'licenses.txt'), 'w', encoding='utf-8', newline='\n') as f:
        f.write(text)

    every, convert = hashlib.sha256(), hashlib.sha256()
    for name in sorted({**PROGRAMS, **own}):
        convert.update(name.encode() + hashlib.sha256(open(os.path.join(jni, name), 'rb').read()).digest())
    zpath = os.path.join(assets, 'toolchain.zip')
    bad = []
    with zipfile.ZipFile(zpath, 'w', zipfile.ZIP_DEFLATED, compresslevel=6) as z:
        for part in (files, late):
            for arc, src in sorted(part.items()):
                data = src if isinstance(src, bytes) else open(src, 'rb').read()
                if arc.endswith('.sh') or b'\r\n' in data and arc.startswith('ffx/') and arc.endswith(('.py', '.txt')):
                    data = data.replace(b'\r\n', b'\n')
                bad += check(arc, data, '' if isinstance(src, bytes) else src)
                d = arc.encode() + b'\0' + hashlib.sha256(data).digest()
                every.update(d)
                if part is files:
                    convert.update(d)
                z.writestr(zipfile.ZipInfo(arc, (2026, 1, 1, 0, 0, 0)), data, zipfile.ZIP_DEFLATED)
    for n in os.listdir(jni):
        bad += check(n, open(os.path.join(jni, n), 'rb').read(), '')
    if bad:
        os.remove(zpath)
        sys.exit('not packed:\n  ' + '\n  '.join(bad[:40]))
    for n, h in (('toolchain.version', every), ('convert.version', convert)):
        with open(os.path.join(assets, n), 'w', newline='\n') as f:
            f.write(h.hexdigest()[:16] + '\n')
    print(f'{len(files) + len(late)} files, {len(rt)} runtime objects, toolchain.zip {os.path.getsize(zpath) >> 20} MB; no game code found')


USER = os.path.basename(os.path.expanduser('~')).encode()
GAME_CODE = re.compile(rb'\bL_[0-9A-F]{8}:|\bvoid (?:sub|share|x87[lv])_[0-9A-F]{8}\(void\) \{')


def check(arc, data, src):
    """Why a file may not be shared: made from the game, or naming this PC's user or folders."""
    out = []
    p = os.path.abspath(src).replace('\\', '/') if src else ''
    if '/gen/' in p and 'site-packages' not in p or p.endswith('.inc') and '/ffx-recomp/runtime' in p:
        out.append(f'{arc}: from {p}')
    if arc.startswith('ffx/'):
        if data[:4] == b'\x7fELF' and re.search(rb'\0(?:x87[lv]|share)_[0-9A-F]{8}\0', data):
            out.append(f'{arc}: holds lifted functions')
        if arc.endswith(('.c', '.h', '.inc')) and GAME_CODE.search(data):
            out.append(f'{arc}: holds lifted C')
    if len(USER) > 3 and re.search(rb'Users[\\/]+' + re.escape(USER), data, re.I) or b'Final Fantasy/ffx-recomp' in data or b'Final Fantasy\\ffx-recomp' in data:
        out.append(f'{arc}: names a folder of this PC')
    return out


if __name__ == '__main__':
    main()
