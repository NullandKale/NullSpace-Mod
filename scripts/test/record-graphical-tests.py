"""Record every graphical test, with persistent names, into one chaptered MP4.

Windows only; requires Python, Pillow, windows-capture and ffmpeg/ffprobe.
Install capture dependencies locally with:
    python -m pip install --target build/video-capture-tools windows-capture==2.0.1
Java sources are never edited. Run: python scripts/test/record-graphical-tests.py
"""

import argparse
import ctypes
from ctypes import wintypes
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import threading
import time


ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'build/video-capture-tools'))
POWERSHELL = str(Path(os.environ.get('SystemRoot', 'C:/Windows')) / 'System32/WindowsPowerShell/v1.0/powershell.exe')
USER = ctypes.windll.user32
USER.SetProcessDPIAware()
CALLBACK = ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)
USER.GetWindowTextW.argtypes = [wintypes.HWND, wintypes.LPWSTR, ctypes.c_int]
USER.SetWindowTextW.argtypes = [wintypes.HWND, wintypes.LPCWSTR]
USER.GetClassNameW.argtypes = [wintypes.HWND, wintypes.LPWSTR, ctypes.c_int]
USER.IsWindowVisible.argtypes = [wintypes.HWND]
USER.IsWindow.argtypes = [wintypes.HWND]
USER.SetWindowPos.argtypes = [wintypes.HWND, wintypes.HWND, ctypes.c_int, ctypes.c_int, ctypes.c_int, ctypes.c_int, wintypes.UINT]
USER.EnumWindows.argtypes = [CALLBACK, wintypes.LPARAM]
USER.GetWindowThreadProcessId.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.DWORD)]


def utc():
    return datetime.now(timezone.utc).isoformat()


KERNEL = ctypes.WinDLL('kernel32', use_last_error=True)
KERNEL.CreateFileW.argtypes = [wintypes.LPCWSTR, wintypes.DWORD, wintypes.DWORD, wintypes.LPVOID, wintypes.DWORD, wintypes.DWORD, wintypes.HANDLE]
KERNEL.CreateFileW.restype = wintypes.HANDLE
GENERIC_READ, OPEN_EXISTING, SHARE_ALL = 0x80000000, 3, 0x1 | 0x2 | 0x4


def open_shared(path):
    """Opens a file for reading with delete sharing. The client and the scripts publish their files by moving a new copy over the old one, and Windows refuses
    that move while any handle holds the file without delete sharing, which Python's own open() leaves out."""
    handle = KERNEL.CreateFileW(str(path), GENERIC_READ, SHARE_ALL, None, OPEN_EXISTING, 0x80, None)
    if handle is None or handle == wintypes.HANDLE(-1).value:
        error = ctypes.get_last_error()
        raise FileNotFoundError(error, ctypes.FormatError(error), str(path)) if error in (2, 3) else OSError(error, ctypes.FormatError(error), str(path))
    import msvcrt
    return open(msvcrt.open_osfhandle(handle, os.O_RDONLY), 'r', encoding='utf-8-sig')


def read_json(path, default=None):
    try:
        with open_shared(path) as stream:
            return json.loads(stream.read())
    except (OSError, ValueError):
        return default


KERNEL.SetFileInformationByHandle.argtypes = [wintypes.HANDLE, ctypes.c_int, ctypes.c_void_p, wintypes.DWORD]
KERNEL.SetFileInformationByHandle.restype = wintypes.BOOL
KERNEL.CloseHandle.argtypes = [wintypes.HANDLE]


def replace(source, destination):
    """Moves source over destination as AtomicFiles.promote does: a rename with POSIX semantics, which Windows lets through while a reader that shares delete
    has the destination open (an ordinary replacing move is refused then). A volume without POSIX renames gets the ordinary move. A refused move fails at
    once, naming the file: a reader without delete sharing is a bug of ours."""
    handle = KERNEL.CreateFileW(str(source), 0x00010000, SHARE_ALL, None, OPEN_EXISTING, 0x80, None)
    if handle is None or handle == wintypes.HANDLE(-1).value:
        error = ctypes.get_last_error()
        raise OSError(error, ctypes.FormatError(error), str(source))
    name = str(Path(destination).resolve())

    class RenameInfo(ctypes.Structure):
        _fields_ = [('Flags', wintypes.DWORD), ('RootDirectory', wintypes.HANDLE), ('FileNameLength', wintypes.DWORD), ('FileName', ctypes.c_wchar * (len(name) + 1))]
    info = RenameInfo(0x1 | 0x2, None, 2 * len(name), name)
    try:
        if KERNEL.SetFileInformationByHandle(handle, 22, ctypes.byref(info), ctypes.sizeof(info)):
            return
        error = ctypes.get_last_error()
    finally:
        KERNEL.CloseHandle(handle)
    if error in (50, 87):
        os.replace(source, destination)
        return
    reason = 'the move replacing it was refused: a reader holds it open without delete sharing' if error in (5, 32) else ctypes.FormatError(error)
    raise PermissionError(error, reason, str(destination))


def write_json(path, value):
    """Publishes a JSON file by moving a complete copy over it (replace)."""
    temporary = path.with_suffix(path.suffix + '.tmp')
    temporary.write_text(json.dumps(value, indent=2), encoding='utf-8')
    replace(temporary, path)


def java_hashes():
    return {str(p.relative_to(ROOT)): hashlib.sha256(p.read_bytes()).hexdigest()
            for p in sorted((ROOT / 'src').rglob('*.java'))}


def java_args(path, values):
    path.write_text('\n'.join('"' + str(v).replace('\\', '\\\\').replace('"', '\\"') + '"'
                              for v in values) + '\n', encoding='utf-8')


def find_window(pid):
    found = []

    @CALLBACK
    def visit(hwnd, unused):
        owner = wintypes.DWORD()
        USER.GetWindowThreadProcessId(hwnd, ctypes.byref(owner))
        if owner.value == pid and USER.IsWindowVisible(hwnd):
            name = ctypes.create_unicode_buffer(256)
            USER.GetClassNameW(hwnd, name, 256)
            if name.value.startswith('SDL'):
                found.append(hwnd)
                return False
        return True

    USER.EnumWindows(visit, 0)
    return found[0] if found else None


def probe(path):
    return json.loads(subprocess.check_output([
        'ffprobe', '-v', 'error', '-show_entries',
        'format=duration:stream=width,height,nb_frames,r_frame_rate', '-of', 'json', str(path)]))


def self_check(run, fps):
    """Exercise native capture, live labels and encoding without launching Minecraft."""
    lock_path = run / 'lock-check.json'
    write_json(lock_path, {'before': True})
    # A reader of ours holding the file open must not stop it being replaced.
    with open_shared(lock_path) as reader:
        write_json(lock_path, {'after': True})
        assert json.loads(reader.read()) == {'before': True}
    assert read_json(lock_path) == {'after': True}
    USER.CreateWindowExW.restype = wintypes.HWND
    USER.CreateWindowExW.argtypes = [wintypes.DWORD, wintypes.LPCWSTR, wintypes.LPCWSTR, wintypes.DWORD,
                                     ctypes.c_int, ctypes.c_int, ctypes.c_int, ctypes.c_int,
                                     wintypes.HWND, wintypes.HMENU, wintypes.HINSTANCE, wintypes.LPVOID]
    USER.DestroyWindow.argtypes = [wintypes.HWND]
    hwnd = USER.CreateWindowExW(0, 'STATIC', 'NullSpace recording check - visible native content',
                                0x10CF0000, 80, 80, 800, 480, None, None, None, None)
    if not hwnd:
        raise ctypes.WinError()
    USER.UpdateWindow(hwnd)
    recording = Recording(run, 'capture-self-check', hwnd, fps, 'CaptureSelfCheck.FirstLabel')
    try:
        message = wintypes.MSG()
        deadline = time.monotonic() + 7
        while time.monotonic() < deadline:
            while USER.PeekMessageW(ctypes.byref(message), None, 0, 0, 1):
                USER.TranslateMessage(ctypes.byref(message))
                USER.DispatchMessageW(ctypes.byref(message))
            if time.monotonic() > deadline - 4:
                recording.set_label('CaptureSelfCheck.SecondLabel')
                USER.SetWindowPos(hwnd, None, 80, 80, 620, 380, 0x14)
            time.sleep(.02)
        result = recording.finish()
    finally:
        USER.DestroyWindow(hwnd)
    from PIL import Image, ImageStat
    for second in (1, 3):
        target = run / f'self-check-{second}.png'
        subprocess.run(['ffmpeg', '-y', '-v', 'error', '-ss', str(second), '-i', str(recording.file), '-frames:v', '1', str(target)], check=True)
        with Image.open(target) as frame:
            header = ImageStat.Stat(frame.crop((0, 0, 1280, 80)).convert('L'))
            body = ImageStat.Stat(frame.crop((100, 160, 1180, 700)).convert('L'))
            if header.stddev[0] < 5 or body.mean[0] < 10:
                raise RuntimeError('Native window or persistent label was not captured')
    write_json(run / 'self-check.json', result)
    print('Native window capture and live labels passed: ' + str(recording.file), flush=True)


class WindowRecording:
    def __init__(self, folder, name, hwnd, fps, initial):
        self.folder, self.name, self.fps = folder, name, fps
        self.file = folder / (name + '.mp4')
        self.label_file = folder / (name + '-label.txt')
        self.events = []
        self.label = None
        self.started = utc()
        self.clock = time.monotonic()
        self.set_label(initial)
        from windows_capture import WindowsCapture
        import cv2
        from PIL import Image, ImageDraw, ImageFont

        self.latest = None
        self.frames = 0
        self.failure = None
        self.stopping = threading.Event()
        self.error = open(folder / (name + '-ffmpeg.log'), 'w', encoding='utf-8')
        # WGC targets the owned HWND directly, supports OpenGL and follows resize.
        # Feed a fixed canvas to ffmpeg, so resizing cannot terminate encoding.
        self.process = subprocess.Popen([
            'ffmpeg', '-y', '-hide_banner', '-loglevel', 'warning', '-f', 'rawvideo',
            '-pixel_format', 'rgb24', '-video_size', '1280x800', '-framerate', str(fps), '-i', 'pipe:0',
            '-an', '-c:v', 'libx264', '-preset', 'veryfast', '-threads', '2',
            '-crf', '22', '-g', str(fps * 2), '-pix_fmt', 'yuv420p',
            '-movflags', '+frag_keyframe+empty_moov+default_base_moof', self.file.name],
            cwd=folder, stdin=subprocess.PIPE, stdout=subprocess.DEVNULL, stderr=self.error)
        self.capture = WindowsCapture(cursor_capture=False, draw_border=False, window_hwnd=int(hwnd))
        last_capture = [0.]

        @self.capture.event
        def on_frame_arrived(frame, capture_control):
            now = time.monotonic()
            if now - last_capture[0] < 1 / fps:
                return
            last_capture[0] = now
            ratio = min(1280 / frame.width, 720 / frame.height)
            pixels = cv2.resize(frame.frame_buffer, (max(1, round(frame.width * ratio)), max(1, round(frame.height * ratio))))
            self.latest = Image.fromarray(cv2.cvtColor(pixels, cv2.COLOR_BGRA2RGB))

        @self.capture.event
        def on_closed():
            pass

        self.control = self.capture.start_free_threaded()
        font = ImageFont.truetype(str(folder / 'font.ttf'), 18)

        def write_frames():
            try:
                while not self.stopping.is_set():
                    frame = Image.new('RGB', (1280, 800), '#101820')
                    latest = self.latest
                    if latest is not None:
                        frame.paste(latest, ((1280 - latest.width) // 2, 80 + (720 - latest.height) // 2))
                    draw = ImageDraw.Draw(frame)
                    label = self.label or 'Preparing graphical tests'
                    draw.text((16, 8), label.rsplit('.', 1)[-1], font=font, fill='white')
                    draw.text((16, 32), label, font=font, fill='white')
                    draw.text((16, 56), f'NullSpace graphical tests | {self.frames / fps:.1f}s', font=font, fill='#9ed8f5')
                    self.process.stdin.write(frame.tobytes())
                    self.frames += 1
                    if self.frames % (fps * 10) == 0 and latest is not None:
                        frame.save(folder / (name + '-preview.png'))
                    delay = self.clock + self.frames / fps - time.monotonic()
                    self.stopping.wait(max(0, delay))
            except Exception as error:
                self.failure = str(error)

        self.writer = threading.Thread(target=write_frames, name=name, daemon=True)
        self.writer.start()

    def set_label(self, name):
        if name == self.label:
            return
        self.label = name
        simple = name.rsplit('.', 1)[-1]
        text = f'{simple}\n{name}\nNullSpace graphical test recording'
        # ffmpeg briefly opens the label on each frame; retry atomic replacement.
        temporary = self.label_file.with_suffix('.tmp')
        temporary.write_text(text, encoding='utf-8')
        for attempt in range(20):
            try:
                temporary.replace(self.label_file)
                break
            except PermissionError:
                if attempt == 19:
                    raise
                time.sleep(.01)
        self.events.append({'seconds': time.monotonic() - self.clock, 'name': name})

    def finish(self):
        self.stopping.set()
        self.writer.join(timeout=15)
        if not self.control.is_finished():
            self.control.stop()
        if self.process.poll() is None:
            try:
                self.process.stdin.close()
                self.process.wait(timeout=15)
            except (BrokenPipeError, subprocess.TimeoutExpired):
                self.process.kill()
                self.process.wait()
        self.error.close()
        if not self.file.exists():
            raise RuntimeError(f'Recording missing: {self.file}')
        info = probe(self.file)
        if self.failure:
            raise RuntimeError('Recorder failed: ' + self.failure)
        if self.latest is None:
            raise RuntimeError('No window frames were captured: ' + self.name)
        receipt = {'file': self.file.name, 'startedUtc': self.started,
                   'events': self.events, 'metadata': info,
                   'seconds': float(info['format']['duration'])}
        write_json(self.folder / (self.name + '-recording.json'), receipt)
        return receipt


class Recording:
    """Keep each native capture session in its own process.

    The native WGC extension crashed when a third session was started after two
    completed sessions. Isolation preserves completed footage and test scheduling.
    """

    def __init__(self, folder, name, hwnd, fps, initial):
        self.folder, self.name = folder, name
        self.file = folder / (name + '.mp4')
        self.label_file = folder / (name + '-requested-label.txt')
        self.stop_file = folder / (name + '-stop')
        self.label = None
        self.set_label(initial)
        self.log = open(folder / (name + '-capture-worker.log'), 'w', encoding='utf-8')
        self.process = subprocess.Popen([
            sys.executable, str(Path(__file__).resolve()), '--capture-window', str(int(hwnd)),
            '--clip-name', name, '--output', str(folder), '--fps', str(fps)],
            stdout=self.log, stderr=subprocess.STDOUT)

    def set_label(self, name):
        if name != self.label:
            write_json(self.label_file, {'name': name})
            self.label = name

    def finish(self):
        self.stop_file.touch()
        try:
            self.process.wait(timeout=30)
        except subprocess.TimeoutExpired:
            self.process.kill()
            self.process.wait()
        self.log.close()
        receipt = read_json(self.folder / (self.name + '-recording.json'))
        if self.process.returncode or not receipt:
            raise RuntimeError(f'Capture worker failed for {self.name}, exit {self.process.returncode}; see its capture-worker.log')
        return receipt


def capture_window(folder, name, hwnd, fps):
    requested = folder / (name + '-requested-label.txt')
    time.sleep(.5)  # Let an asynchronously resized SDL window settle before WGC opens it.
    recording = WindowRecording(folder, name, hwnd, fps, read_json(requested)['name'])
    try:
        while not (folder / (name + '-stop')).exists() and USER.IsWindow(hwnd):
            label = read_json(requested)
            if label:
                recording.set_label(label['name'])
            time.sleep(.05)
    finally:
        recording.finish()


def start_client(spec, run, name, classes, flags, seconds):
    work = run / name
    work.mkdir()
    (work / 'eula.txt').write_text('eula=true\n')
    resources = ROOT / 'build/resources/gametest'
    copied = work / 'resources'
    shutil.copytree(resources, copied)
    mod = read_json(copied / 'fabric.mod.json')
    mod['entrypoints']['fabric-client-gametest'] = classes
    write_json(copied / 'fabric.mod.json', mod)
    launch = (ROOT / '.gradle/loom-cache/launch.cfg').read_text(encoding='utf-8')
    launch = launch.replace(str(resources), str(copied))
    (work / 'launch.cfg').write_text(launch, encoding='utf-8')
    classpath = spec['classpath'].replace(str(resources).replace('\\', '\\\\'), str(copied).replace('\\', '\\\\')).replace(str(resources), str(copied))
    args = [v for v in spec['jvmArgs'] if not v.startswith(('@', '-Dfabric.dli.config=', '-Xmx', '-Dnullspace.test.banner='))]
    args += ['-Xmx8G', '-Dfabric.dli.config=' + str(work / 'launch.cfg'), '-Dnullspace.test.banner=true'] + flags
    args += ['-cp', classpath, spec['mainClass']] + spec['args']
    args += ['--gameDir', str(work), '--width', '1280', '--height', '720']
    java_args(work / 'launch.args', args)
    out, err = open(work / 'test.log', 'w'), open(work / 'test.err.log', 'w')
    process = subprocess.Popen([spec['executable'], '@' + str(work / 'launch.args')], cwd=work, stdout=out, stderr=err)
    return {'name': name, 'work': work, 'classes': classes, 'process': process,
            'out': out, 'err': err, 'recording': None, 'started': time.monotonic(),
            'deadline': time.monotonic() + seconds, 'current': '', 'last_progress': time.monotonic()}


def gather_timings(work, recording):
    receipt = read_json(work / 'nullspace-test-evidence.json', {})
    recording['tests'] = receipt.get('timings', {})
    recording['runningAtExit'] = receipt.get('running', '')
    return receipt


def encode_final(run, recordings, inventory, outcomes):
    ordered = sorted(recordings, key=lambda row: row['file'])
    (run / 'clips.txt').write_text(''.join(f"file '{row['file']}'\n" for row in ordered), encoding='utf-8')
    chapters, offset = [], 0.
    for clip in ordered:
        start = datetime.fromisoformat(clip['startedUtc'])
        marks = [(0., clip['file'].removesuffix('.mp4') + ' / startup')]
        for name, timing in clip.get('tests', {}).items():
            at = (datetime.fromisoformat(timing['startedUtc'].replace('Z', '+00:00')) - start).total_seconds()
            marks.append((max(0., min(clip['seconds'], at)), name))
        if not clip.get('tests'):
            marks += [(e['seconds'], e['name']) for e in clip['events']]
        # A test beginning at zero replaces the generic startup chapter.
        marks = sorted(dict(marks).items())
        for i, (at, title) in enumerate(marks):
            end = marks[i + 1][0] if i + 1 < len(marks) else clip['seconds']
            if end > at:
                chapters.append({'start': offset + at, 'end': offset + end, 'test': title})
        offset += clip['seconds']
    metadata = ';FFMETADATA1\ntitle=NullSpace - Every graphical test\n'
    for chapter in chapters:
        title = chapter['test'].replace('\\', '\\\\').replace('=', '\\=').replace(';', '\\;').replace('#', '\\#')
        metadata += f"[CHAPTER]\nTIMEBASE=1/1000\nSTART={round(chapter['start']*1000)}\nEND={round(chapter['end']*1000)}\ntitle={title}\n"
    (run / 'chapters.ffmetadata').write_text(metadata, encoding='utf-8')
    write_json(run / 'chapters.json', chapters)
    final = run / 'all-graphical-tests.mp4'
    subprocess.run(['ffmpeg', '-y', '-v', 'error', '-f', 'concat', '-safe', '0', '-i', 'clips.txt',
                    '-i', 'chapters.ffmetadata', '-map_metadata', '1', '-map_chapters', '1',
                    '-c', 'copy', '-movflags', '+faststart', final.name], cwd=run, check=True)
    checked = subprocess.run(['ffmpeg', '-v', 'error', '-i', str(final), '-f', 'null', '-'], capture_output=True, text=True, check=True)
    if checked.stderr.strip():
        raise RuntimeError(checked.stderr)
    write_json(run / 'video.json', {'file': final.name, 'metadata': probe(final), 'chapters': len(chapters),
                                    'classes': inventory, 'outcomes': outcomes, 'decoded': True})
    lines = [f"{int(c['start']//3600):02}:{int(c['start']//60)%60:02}:{int(c['start'])%60:02}  {c['test']}" for c in chapters]
    (run / 'chapters.txt').write_text('\n'.join(lines) + '\n', encoding='utf-8')
    return final


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path)
    parser.add_argument('--workers', type=int, choices=(1, 2), default=2)
    parser.add_argument('--fps', type=int, default=10)
    parser.add_argument('--skip-build', action='store_true')
    parser.add_argument('--skip-multiplayer', action='store_true')
    parser.add_argument('--self-check', action='store_true')
    parser.add_argument('--classes', nargs='+', help='Record only these registered classes (for focused capture repairs)')
    parser.add_argument('--capture-window', type=int, help=argparse.SUPPRESS)
    parser.add_argument('--clip-name', help=argparse.SUPPRESS)
    args = parser.parse_args()
    try:
        import windows_capture  # Check dependencies before launching any game clients.
    except ImportError as error:
        raise RuntimeError('Install capture dependencies using the command in this script docstring') from error
    for program in ('ffmpeg', 'ffprobe'):
        if not shutil.which(program):
            raise RuntimeError(program + ' is not on PATH')
    if args.capture_window:
        capture_window(args.output.resolve(), args.clip_name, args.capture_window, args.fps)
        return
    run = (args.output or ROOT / 'build/videos' / ('all-tests-' + datetime.now().strftime('%Y%m%d-%H%M%S'))).resolve()
    run.mkdir(parents=True)
    if shutil.disk_usage(run).free < 4 * 1024**3:
        raise RuntimeError('At least 4 GiB free space is required')
    shutil.copyfile(Path(os.environ.get('SystemRoot', 'C:/Windows')) / 'Fonts/consola.ttf', run / 'font.ttf')
    if args.self_check:
        self_check(run, args.fps)
        return
    before = java_hashes()
    write_json(run / 'java-before.json', before)
    if not args.skip_build:
        with open(run / 'build.log', 'w') as log:
            subprocess.run([POWERSHELL, '-NoProfile', '-File', str(ROOT / 'scripts/build/Invoke-Gradle.ps1'),
                            'gametestClasses', 'processGametestResources', 'exportLocalClientLaunch', '--console=plain'],
                           cwd=ROOT, stdout=log, stderr=subprocess.STDOUT, check=True)
    inventory = read_json(ROOT / 'src/gametest/resources/fabric.mod.json')['entrypoints']['fabric-client-gametest']
    discovered = []
    for source in (ROOT / 'src/gametest/java').rglob('*.java'):
        if 'implements FabricClientGameTest' in source.read_text(encoding='utf-8'):
            discovered.append('.'.join(source.relative_to(ROOT / 'src/gametest/java').with_suffix('').parts))
    if set(inventory) != set(discovered):
        raise RuntimeError(f'Graphical inventory mismatch: {set(discovered) ^ set(inventory)}')
    if args.classes:
        if set(args.classes) - set(inventory):
            raise RuntimeError('Focused capture contains an unregistered class')
        inventory = args.classes
    write_json(run / 'inventory.json', inventory)
    # Keep two stable class groups, and continue all remaining classes after a failure.
    bins = [inventory[i::args.workers] for i in range(args.workers)]
    spec = read_json(ROOT / 'build/local-client-launch.json')
    flags = ['-Dnullspace.video.effects=true', '-Dnullspace.video.skyfall=true',
             '-Dnullspace.video.spaceGrid=true', '-Dnullspace.video.seed=20261115', '-Dnullspace.perf.graphics=true',
             '-Dnullspace.perf.fog=true', '-Dnullspace.review.ground=true', '-Dnullspace.review.planets=true']
    active, recordings, outcomes = [], [], {}
    try:
        for index, classes in enumerate(bins):
            if index:
                time.sleep(15)
            active.append(start_client(spec, run, f'graphics-{index+1}-part01', classes, flags, 3600))
        last_report = 0.
        while active:
            for item in active[:]:
                process, work = item['process'], item['work']
                evidence = read_json(work / 'nullspace-test-evidence.json', {})
                for name in evidence.get('completed', []):
                    outcomes[name] = 'passed'
                current = evidence.get('running', '')
                if current:
                    item['current'] = current
                if item['recording'] is None and process.poll() is None:
                    hwnd = find_window(process.pid)
                    if hwnd:
                        # GameTest fixes its framebuffer size. Resizing the native
                        # window crops that framebuffer instead of resizing it.
                        # WGC captures overlapping windows independently, so keep
                        # their original sizes and stagger positions only.
                        index = int(item['name'].split('-')[1]) - 1
                        USER.SetWindowPos(hwnd, 0, index * 80, 40, 0, 0, 0x4015)
                        item['recording'] = Recording(run, item['name'], hwnd, args.fps, current or 'Preparing graphical tests')
                if item['recording'] and current:
                    item['recording'].set_label(current)
                elif item['recording'] and 'running' in evidence:
                    completed = evidence.get('completed', [])
                    item['recording'].set_label('Between tests - last completed ' + (completed[-1].rsplit('.', 1)[-1] if completed else 'none'))
                if time.monotonic() > item['deadline']:
                    process.kill()
                    process.wait()
                    item['timeout'] = True
                if process.poll() is not None:
                    process.wait()
                    item['out'].close()
                    item['err'].close()
                    if item['recording']:
                        clip = item['recording'].finish()
                        gather_timings(work, clip)
                        recordings.append(clip)
                        write_json(run / 'recordings.json', recordings)
                    for name in evidence.get('completed', []):
                        outcomes[name] = 'passed'
                    remaining = [name for name in item['classes'] if name not in outcomes]
                    if remaining:
                        failed = current or item['current'] or remaining[0]
                        outcomes[failed] = 'timeout' if item.get('timeout') else 'failed'
                        remaining = [name for name in remaining if name != failed]
                    active.remove(item)
                    if remaining:
                        stem, part = item['name'].rsplit('part', 1)
                        active.append(start_client(spec, run, stem + 'part' + f'{int(part)+1:02}', remaining, flags, 3600))
            progress = {'status': 'recording', 'completed': len(outcomes), 'total': len(inventory),
                        'outcomes': outcomes, 'active': [{'pid': i['process'].pid, 'work': str(i['work']),
                        'test': i['current'], 'recording': i['recording'].file.name if i['recording'] else None} for i in active]}
            write_json(run / 'progress.json', progress)
            if time.monotonic() - last_report >= 30:
                print(json.dumps(progress), flush=True)
                last_report = time.monotonic()
            time.sleep(.1)
        if not args.skip_multiplayer:
            record_multiplayer(run, recordings, args.fps)
        covered = {name for clip in recordings for name in clip.get('tests', {})}
        covered.update(clip['runningAtExit'] for clip in recordings if clip.get('runningAtExit'))
        if set(inventory) - covered:
            raise RuntimeError('Tests missing from recording: ' + ', '.join(sorted(set(inventory) - covered)))
        final = encode_final(run, recordings, inventory, outcomes)
        after = java_hashes()
        differences = [name for name in sorted(before.keys() | after.keys()) if before.get(name) != after.get(name)]
        write_json(run / 'java-verification.json', {'unchanged': not differences, 'files': len(after), 'differences': differences})
        if differences:
            raise RuntimeError('Java files changed during recording: ' + ', '.join(differences))
        write_json(run / 'progress.json', {'status': 'complete', 'file': str(final), 'outcomes': outcomes})
        print(str(final), flush=True)
    finally:
        for item in active:
            if item['process'].poll() is None:
                item['process'].kill()
                item['process'].wait()
            if item['recording']:
                item['recording'].finish()
        # Reuse the repository's guarded cleanup, restricted to this run's test worlds.
        script = run / 'cleanup.ps1'
        script.write_text("Import-Module '" + str(ROOT / 'scripts/lib/TestWorldCleanup.psm1').replace("'", "''") + "' -Force\n" +
                          "Get-ChildItem -LiteralPath '" + str(run).replace("'", "''") + "' -Directory | ForEach-Object { Remove-TestWorlds -Workspace '" + str(ROOT).replace("'", "''") + "' -WorkRoot $_.FullName }\n", encoding='utf-8-sig')
        with open(run / 'cleanup.log', 'w') as log:
            subprocess.run([POWERSHELL, '-NoProfile', '-File', str(script)], stdout=log, stderr=subprocess.STDOUT)


def record_multiplayer(run, recordings, fps):
    work = run / 'multiplayer'
    log = open(run / 'multiplayer-runner.log', 'w')
    process = subprocess.Popen([POWERSHELL, '-NoProfile', '-File', str(ROOT / 'scripts/test/multiplayer-test.ps1'),
                                '-SkipBuild', '-TimeoutSeconds', '1500', '-ArtifactRoot', str(work)],
                               cwd=ROOT, stdout=log, stderr=subprocess.STDOUT)
    owned, seen = {}, set()
    try:
        while process.poll() is None:
            for role in ('pilot', 'crew'):
                clients = read_json(work / 'client-processes.json', [])
                if isinstance(clients, dict):
                    clients = [clients]
                if role not in seen:
                    for client in clients:
                        if client['role'] != role:
                            continue
                        hwnd = find_window(int(client['pid']))
                        if hwnd:
                            index = 0 if role == 'pilot' else 1
                            USER.SetWindowPos(hwnd, 0, index * 80, 40, 0, 0, 0x4015)
                            owned[role] = Recording(run, 'multiplayer-' + role, hwnd, fps, 'LocalMultiplayerTest - ' + role)
                            seen.add(role)
            time.sleep(.5)
        process.wait()
        if seen != {'pilot', 'crew'}:
            raise RuntimeError('A multiplayer client was not captured: ' + ', '.join({'pilot', 'crew'} - seen))
        write_json(run / 'multiplayer-outcome.json', {'exitCode': process.returncode, 'result': read_json(work / 'result.json')})
    finally:
        if process.poll() is None:
            process.terminate()
            process.wait()
        for recording in owned.values():
            recordings.append(recording.finish())
        write_json(run / 'recordings.json', recordings)
        log.close()


if __name__ == '__main__':
    main()
