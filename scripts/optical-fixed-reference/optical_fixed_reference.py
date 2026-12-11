"""run/client_1 J-16D 实机输入；场景准备使用 JDI，正式扫描只发送真实 Win32 输入。"""
import argparse
import contextlib
import ctypes
import datetime
import hashlib
import json
import math
import pathlib
import re
import subprocess
import sys
import time
from ctypes import wintypes
from PIL import ImageGrab

HERE = pathlib.Path(__file__).resolve().parent
ROOT = HERE.parent
PROJECT = HERE.parents[2]
CLIENT = PROJECT / 'run/client_1'
CONFIG = CLIENT / 'limitless_vehicle/rvp/data/rvp/vehicles/j16d.json'
LOG = CLIENT / 'logs/rvp_optical_sight_debug.log'
JDK = pathlib.Path(r'C:\Users\FishKing0721\.jdks\ms-17.0.16\bin')
USER = ctypes.windll.user32
USER.SetProcessDPIAware()
USER.GetForegroundWindow.restype = wintypes.HWND
USER.SetForegroundWindow.argtypes = [wintypes.HWND]
USER.ShowWindow.argtypes = [wintypes.HWND, ctypes.c_int]
USER.GetWindowRect.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.RECT)]
USER.PostMessageW.argtypes = [wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPARAM]


def event(kind, **details):
    with (ROOT / 'automation-events.jsonl').open('a', encoding='utf-8') as stream:
        stream.write(json.dumps({'kind': kind, 'utc': datetime.datetime.now(datetime.timezone.utc).isoformat(),
                                 'monotonic': time.monotonic(), **details}, ensure_ascii=False) + '\n')


def probe(*args, timeout=35):
    result = subprocess.run([str(JDK / 'java.exe'), '--add-modules', 'jdk.jdi', '-cp', str(HERE),
                             'OpticalFixedReferenceProbe', *map(str, args)], cwd=PROJECT,
                            capture_output=True, text=True, encoding='utf-8', errors='replace', timeout=timeout)
    if result.returncode:
        raise RuntimeError(result.stdout + result.stderr)
    return result.stdout


def command(*values):
    return probe('command', *values)


def target(activate=True):
    handles = []
    @ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)
    def visit(handle, unused):
        title = ctypes.create_unicode_buffer(512)
        USER.GetWindowTextW(handle, title, len(title))
        if USER.IsWindowVisible(handle) and 'Minecraft' in title.value:
            handles.append((handle, title.value))
        return True
    USER.EnumWindows(visit, 0)
    if len(handles) != 1:
        raise RuntimeError(f'需要唯一 Minecraft 窗口：{handles}')
    handle, _ = handles[0]
    if activate and USER.GetForegroundWindow() != handle:
        USER.ShowWindow(handle, 9)
        USER.SetForegroundWindow(handle)
        time.sleep(.2)
    if USER.GetForegroundWindow() != handle:
        event('invalid_foreground', window=handles)
        raise RuntimeError('Minecraft 不再是前台窗口，本段停止并保留无效证据')
    return handle


def key_down(code):
    target()
    USER.keybd_event(code, 0, 0, 0)
    event('key_down', code=code)


def key_up(code):
    USER.keybd_event(code, 0, 2, 0)
    event('key_up', code=code)


def key(code, after=.3):
    key_down(code)
    time.sleep(.04)
    key_up(code)
    time.sleep(after)


def zoom(value):
    for unused in range(3):
        if abs(scalar(latest(), 'zoom')-value)<1e-5:
            return
        target()
        USER.mouse_event(8, 0, 0, 0, 0)
        time.sleep(.04)
        USER.mouse_event(16, 0, 0, 0, 0)
        event('zoom_right_click')
        time.sleep(.4)
    raise AssertionError(f'真实右键没有切到预期倍率{value}：{latest()}')


def capture(name):
    handle = target()
    rect = wintypes.RECT()
    USER.GetWindowRect(handle, ctypes.byref(rect))
    path = ROOT / f'{name}.png'
    ImageGrab.grab(bbox=(rect.left, rect.top, rect.right, rect.bottom)).save(path)
    return str(path)


def click(x, y):
    # 菜单准备阶段的客户区坐标点击；正式观瞄扫描不调用。
    handle = target()
    point = wintypes.POINT(x, y)
    USER.ClientToScreen(handle, ctypes.byref(point))
    USER.SetCursorPos(point.x, point.y)
    USER.mouse_event(2, 0, 0, 0, 0)
    time.sleep(.04)
    USER.mouse_event(4, 0, 0, 0, 0)
    time.sleep(.3)
    event('menu_click', x=x, y=y)


def scalar(row, name, default=None):
    value = re.search(r'\b' + re.escape(name) + r'=([-+\d.Ee]+)', row)
    if value:
        return float(value.group(1))
    if default is not None:
        return default
    raise ValueError(f'找不到 {name}: {row}')


def vector(row, name):
    return tuple(map(float, re.search(r'\b' + re.escape(name) + r'=\(([^)]+)\)', row).group(1).split(',')))


def latest(stage='CAMERA_LOWEST'):
    # 诊断每250ms刷新；尾读避免长矩阵反复加载全部历史帧。
    with LOG.open('rb') as stream:
        stream.seek(max(0, LOG.stat().st_size - 350000))
        rows = stream.read().decode('utf-8', errors='replace').splitlines()
    return next(row for row in reversed(rows) if f'stage={stage} ' in row and ' fov=' in row)


def wrap(value):
    return (value + 180) % 360 - 180


def direction(pitch, yaw):
    pitch, yaw = map(math.radians, (pitch, yaw))
    return -math.sin(yaw) * math.cos(pitch), -math.sin(pitch), math.cos(yaw) * math.cos(pitch)


def dot(a, b):
    return sum(x * y for x, y in zip(a, b))


def angle(a, b):
    return math.degrees(math.acos(max(-1, min(1, dot(a, b)))))


def axes(row):
    # 独立按 GameRenderer 逆视图 Ry(-yaw-180) Rx(-pitch) Rz(-roll) 还原最终屏幕三轴。
    p, y, r = (math.radians(-scalar(row, key)) for key in ('event_pitch', 'event_yaw', 'event_roll'))
    y -= math.pi
    def apply(v):
        a, b, c = v[0]*math.cos(r)-v[1]*math.sin(r), v[0]*math.sin(r)+v[1]*math.cos(r), v[2]
        a, b, c = a, b*math.cos(p)-c*math.sin(p), b*math.sin(p)+c*math.cos(p)
        return a*math.cos(y)+c*math.sin(y), b, -a*math.sin(y)+c*math.cos(y)
    return tuple(apply(v) for v in ((0, 0, -1), (0, 1, 0), (1, 0, 0)))


def snapshot(name):
    value = probe('snapshot')
    (ROOT / f'{name}.txt').write_text(value, encoding='utf-8')
    return value


def physical_request(pitch, yaw):
    # 只用于准备初态，正式段不调用。
    probe('request', pitch, yaw)
    event('fixture_request', pitch=pitch, yaw=yaw)
    deadline = time.monotonic() + 8
    while time.monotonic() < deadline:
        time.sleep(.25)
        row = latest('TICK_END')
        if abs(scalar(row, 'actual_pitch') - pitch) < .03 and abs(wrap(scalar(row, 'actual_yaw') - yaw)) < .03:
            return
    raise AssertionError(f'实际机构未就位 {pitch}/{yaw}: {row}')


def clear_locks():
    # 只经真实R执行原有清锁语义；不写lockedEntity或focusLockPos。
    for attempt in range(4):
        value = probe('snapshot')
        if 'station.lockedEntity=' not in value:
            raise AssertionError('未取得实体锁快照，请先compile辅助脚本并确认已入座')
        if 'station.lockedEntity=null' in value and 'station.focusLockPos=null' in value:
            return value
        event('fixture_clear_lock_with_R', attempt=attempt)
        key(0x52, .2)
    raise AssertionError('真实R未清除现有实体/焦点锁：' + probe('snapshot'))


def assert_pure_focus():
    value = probe('snapshot')
    assert 'station.focusLockPos=null' not in value, 'R没有建立焦点：' + value
    assert 'station.lockedEntity=null' in value, '纯焦点场景被原EO实体锁接管：' + value


def preset(pitch, yaw):
    value = clear_locks()
    # C是本体自由观察按住键，镜外不自动从第三人称相机改写场景准备的目标。
    key_down(0x43)
    try:
        probe('neutralControls')
        if 'view.name="SCOPE"' in probe('snapshot'):
            key(0x58)
        # 镜外先设目标，入镜后由本体原同步发送；这一过渡会话不计入正式采样。
        probe('request', 20, yaw)
        key(0x58)
        physical_request(20, yaw)
        physical_request(pitch, yaw)
        # 第二次切镜才在已就位机械角上建立全新手动段。
        key(0x58)
        key(0x58)
    finally:
        key_up(0x43)
    time.sleep(.4)
    value = probe('snapshot')
    if 'view.name="SCOPE"' not in value or 'station.focusLockPos=null' not in value:
        raise AssertionError(value)
    row = latest()
    if 'manual_active=true' not in row:
        raise AssertionError('独立手动显示没有接管，不能用旧画面路径冒充验证：' + row)
    event('fixture_ready', pitch=pitch, yaw=yaw)


def inject(dx, dy, count=1, interval=.03):
    handle = target()
    event('mouse_plan', dx=dx, dy=dy, count=count, interval=interval)
    for index in range(count):
        if USER.GetForegroundWindow() != handle:
            event('invalid_foreground', index=index)
            raise RuntimeError('发送输入期间失焦，本段无效，停止并保留原始证据')
        USER.mouse_event(1, int(dx), int(dy), 0, 0)
        event('mouse', dx=int(dx), dy=int(dy), index=index)
        time.sleep(interval)


def mark(value):
    command('rvpopticaldiag mark ' + value)


@contextlib.contextmanager
def case(batch, name, kind, **details):
    title = f'{batch}-{name}'
    path = ROOT / f'{title}-case.json'
    if path.exists():
        raise AssertionError('保留已有测试段，请使用新batch名称：' + str(path))
    info = {'batch': batch, 'name': name, 'kind': kind, **details}
    path.write_text(json.dumps(info, ensure_ascii=False, indent=2), encoding='utf-8')
    mark(f'fixedref:{batch}:{name}:start')
    # 起始和结束均留足静止原始帧，R段可获得旧焦点/新手动的相邻完整姿态。
    time.sleep(.3)
    capture(title + '-start')
    try:
        yield
        time.sleep(.35)
        mark(f'fixedref:{batch}:{name}:end')
        capture(title + '-end')
        value = snapshot(title + '-snapshot')
        info['completed'] = True
        path.write_text(json.dumps(info, ensure_ascii=False, indent=2), encoding='utf-8')
        row = latest()
        print(json.dumps({'case': title, 'branch': [scalar(row, 'view_branch_pitch', math.nan),
                                                  scalar(row, 'view_branch_yaw', math.nan)],
                          'actual': [scalar(row, 'actual_pitch'), scalar(row, 'actual_yaw')]}, ensure_ascii=False), flush=True)
    except BaseException as failure:
        info['completed'] = False
        info['failure'] = repr(failure)
        path.write_text(json.dumps(info, ensure_ascii=False, indent=2), encoding='utf-8')
        mark(f'fixedref:{batch}:{name}:invalid')
        raise


def wait_idle(seconds=2.5):
    time.sleep(seconds)


def servo(pitch, yaw, max_steps=60):
    """用最终屏幕三轴决定真实鼠标位移；只用于合法闭环路径，不写相机或机构角。"""
    wanted = direction(pitch, yaw)
    for step in range(max_steps):
        f, up, right = axes(latest())
        error = angle(f, wanted)
        if error < .055:
            event('servo_waypoint', pitch=pitch, yaw=yaw, error_degrees=error, iterations=step)
            return error
        # 保留7deg/tick原生0.15*7/16尺度；每步读真实画面，误差灵敏度变化由反馈处理。
        gain = .15 * 7 / 16
        dx = max(-64, min(64, round(math.degrees(math.asin(max(-1, min(1, dot(wanted, right))))) / gain)))
        dy = max(-64, min(64, round(-math.degrees(math.asin(max(-1, min(1, dot(wanted, up))))) / gain)))
        if dx == 0 and dy == 0:
            return error
        inject(dx, dy, interval=.29)
    raise AssertionError(f'屏幕鼠标无法接近合法路径点：{pitch}/{yaw}, error={error}')


def config_manifest():
    paths = [CONFIG, CLIENT / 'options.txt']
    paths += sorted((CLIENT / 'config').rglob('*.toml'))
    paths += sorted((CLIENT / 'config').rglob('*.json'))
    return {str(path.relative_to(PROJECT)).replace('\\', '/'): hashlib.sha256(path.read_bytes()).hexdigest()
            for path in paths if path.is_file()}


def prepare(batch=None, resume=False):
    if batch is not None and not re.fullmatch(r'[A-Za-z0-9_-]+', batch):
        raise ValueError('batch只允许字母、数字、下划线和连字符')
    manifest_path = ROOT / (f'{batch}-manifest.json' if batch else 'initial-manifest.json')
    if manifest_path.exists() and not resume:
        raise AssertionError('本轮初态已记录，不覆盖初态清单')
    original_path = ROOT / 'initial-manifest.json'
    baseline = json.loads(original_path.read_text(encoding='utf-8')) if original_path.exists() else None
    raw = json.loads(CONFIG.read_text(encoding='utf-8'))
    stations = {part['id']: part.get('rot_info') for part in raw['parts'] if part.get('rot_info')}
    source_paths = subprocess.check_output(['git', 'diff', '--name-only', '-z', 'HEAD', '--', '*.java'], cwd=PROJECT).decode('utf-8').strip('\0').split('\0')
    hashes = {path: hashlib.sha256((PROJECT/path).read_bytes()).hexdigest()
              for path in source_paths if path and (PROJECT/path).is_file()}
    script_hashes = {path.name: hashlib.sha256(path.read_bytes()).hexdigest() for path in HERE.iterdir()
                     if path.is_file() and path.suffix in ('.py', '.java', '.gradle', '.md')}
    runtime = probe('snapshot')
    initial = {'batch': batch, 'baseline_manifest': 'initial-manifest.json' if baseline else None,
               'head': subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=PROJECT).decode().strip(),
               'staging_sha256': hashlib.sha256(subprocess.check_output(['git', 'ls-files', '--stage', '-z'], cwd=PROJECT)).hexdigest(),
               'source_sha256': hashes, 'automation_sha256': script_hashes,
               'config_sha256': baseline['config_sha256'] if baseline else config_manifest(),
               'observed_config_sha256': config_manifest(), 'stations': stations,
               'original_runtime': baseline['original_runtime'] if baseline else runtime,
               'this_process_original_runtime': runtime}
    if not manifest_path.exists():
        manifest_path.write_text(json.dumps(initial, ensure_ascii=False, indent=2), encoding='utf-8')
    (ROOT/'active-run.json').write_text(json.dumps({'batch': batch, 'manifest': manifest_path.name}), encoding='utf-8')
    print(probe('zeroGravity'), flush=True)
    print(probe('autoPause', 'false'), flush=True)
    print(probe('neutralControls'), flush=True)
    if 'local.seat=null' in runtime or 'vehicle=null' in runtime:
        # 只乘回既有标记机体；不召唤或替换任何载具。
        command('ride @s mount @e[tag=rvp_optical_fixedref,type=ywzj_vehicle:fixed_wing_vehicle,limit=1]')
        deadline = time.monotonic()+8
        while time.monotonic()<deadline:
            time.sleep(.3)
            value = probe('snapshot')
            if 'station.id="sighting_system"' in value:
                break
        else:
            raise AssertionError('未能乘回已有J-16D第一站，请检查原标记机体，不要召新：' + value)
    command('tp @e[tag=rvp_optical_fixedref,limit=1] 0.5 40 0.5 0 0',
            'gamerule doDaylightCycle false', 'gamerule doMobSpawning false', 'time set noon', 'weather clear')
    time.sleep(.2)
    print(probe('levelServerFixture'), flush=True)
    print(probe('levelFixture'), flush=True)
    command('rvpopticaldiag on', f'rvpopticaldiag mark fixedref:{batch or "initial"}:fixture_ready')
    time.sleep(.4)
    prefix = f'{batch}-' if batch else ''
    snapshot(prefix+'fixture-snapshot')
    capture(prefix+'fixture')
    print(json.dumps(stations, ensure_ascii=False), flush=True)


def run(batch, group):
    if group == 'nadir':
        preset(60, 0)
        with case(batch, 'down_through_nadir', 'down', initial_pitch=60, initial_yaw=0, dx=0, dy=8):
            inject(0, 8, 210, .025)
            wait_idle(.5)
        with case(batch, 'lower_stop_hold', 'stop_hold', bound='max', dx=0, dy=8):
            inject(0, 8, 80, .025)
        with case(batch, 'lower_stop_reverse', 'reverse', bound='max', dx=0, dy=-4):
            inject(0, -4)
            wait_idle(.4)
        preset(20, 0)
        with case(batch, 'upper_stop', 'upper_stop', dx=0, dy=-8):
            inject(0, -8, 160, .025)
        with case(batch, 'upper_stop_reverse', 'reverse', bound='min', dx=0, dy=4):
            inject(0, 4)
            wait_idle(.4)
        preset(149, 0)
        with case(batch, 'diagonal_slide', 'diagonal', dx=4, dy=8):
            inject(4, 8, 80, .025)
        preset(149, 0)
        with case(batch, 'large_input_stop', 'large_stop', dx=0, dy=8000):
            inject(0, 8000)
            wait_idle(2)
    elif group == 'horizontal':
        for pitch in (89, 89.9, 90, 90.1, 91):
            for side in (-1, 1):
                preset(pitch, 0)
                with case(batch, f'near_nadir_{pitch}_{side}', 'near_nadir', initial_pitch=pitch,
                          initial_yaw=0, dx=side*4, dy=0):
                    inject(side*4, 0, 70, .025)
                    wait_idle(.5)
    elif group == 'loops':
        preset(30, 0)
        for side in (1, -1):
            with case(batch, f'circle_{side}', 'circle', initial_pitch=30, initial_yaw=0, side=side):
                for yaw in range(15, 361, 15):
                    servo(30, wrap(side*yaw))
                wait_idle(.4)
        with case(batch, 'mixed_closed_path', 'closed', initial_pitch=30, initial_yaw=0):
            # 整条路径是合法显示光轴；所有动作均由屏幕方向反馈发送真实鼠标完成。
            for pitch, yaw in ((60, 30), (80, 60), (85, 120), (70, 170), (50, -100), (30, 0)):
                servo(pitch, yaw, 90)
            wait_idle(.4)
    elif group == 'focus':
        preset(60, 0)
        with case(batch, 'R_legal_entry', 'R_entry'):
            key(0x52, .4)
            assert_pure_focus()
        with case(batch, 'R_legal_exit_follow', 'R_exit_legal'):
            # 单次真实鼠标制造合法焦点/实际机构间的滞后，随即退出R；不改实际机构角。
            inject(0, -80, interval=.05)
            key(0x52, .03)
            wait_idle(3)
            value = probe('snapshot')
            assert 'station.focusLockPos=null' in value and 'station.lockedEntity=null' in value, '纯焦点退出被EO接管：' + value
        with case(batch, 'R_legal_first_mouse', 'first_mouse', dx=4, dy=0):
            inject(4, 0)
            wait_idle(.5)
        preset(60, 0)
        with case(batch, 'R_first_mouse_while_lagging', 'R_first_mouse_lag'):
            key(0x52, .3)
            assert_pure_focus()
            inject(0, -80, interval=.05)
            key(0x52, .03)
            # 不经过JDI/截图/等待追赶，退出R后第一下立刻发送；才能暴露重置到实际角的问题。
            inject(4, 0, interval=.03)
            wait_idle(3)
        preset(20, 0)
        with case(batch, 'R_outside_prepare', 'R_outside_prepare'):
            key(0x52, .35)
            assert_pure_focus()
            inject(0, -220, interval=.35)
            # 真实R视线必须进入配置上方禁域，不能把有限范围内的等价角误称为超限。
            if axes(latest())[0][1] < .55:
                inject(0, -60, interval=.35)
            assert axes(latest())[0][1] > .55, 'R 视线没有进入真正超限的上方区域'
        with case(batch, 'R_outside_exit_follow', 'R_exit_outside'):
            key(0x52, .03)
            wait_idle(3)
            value = probe('snapshot')
            assert 'station.focusLockPos=null' in value and 'station.lockedEntity=null' in value, '超限纯焦点退出被EO接管：' + value
        with case(batch, 'R_outside_first_mouse', 'first_mouse_inward'):
            row = latest()
            f, up, right = axes(row)
            wanted = direction(scalar(row, 'view_branch_pitch') + 5, scalar(row, 'view_branch_yaw'))
            dx, dy = dot(wanted, right), -dot(wanted, up)
            length = math.hypot(dx, dy)
            inject(round(4*dx/length), round(4*dy/length))
            wait_idle(.5)
        for index in range(3):
            with case(batch, f'R_quick_{index}', 'R_quick'):
                key(0x52, .1)
                key(0x52, .1)
                wait_idle(.3)
    elif group == 'eo':
        # 保留首版100/45真实触发的原EO转换路径；只验显示交接，不要求机构抢占实体锁控制。
        preset(100, 45)
        key(0x52, .4)
        assert_pure_focus()
        with case(batch, 'R_EO_conversion_exit', 'R_exit_EO_conversion', mechanical_follow_required=False):
            inject(0, -180, interval=.05)
            key(0x52, .03)
            wait_idle(3)
            value = probe('snapshot')
            assert 'station.focusLockPos=null' in value, 'R未退出焦点：' + value
            assert 'station.lockedEntity=null' not in value, '本段未重现原EO转换提前return：' + value
    elif group == 'r_recheck':
        preset(60, 0)
        with case(batch, 'R_first_mouse_while_lagging_repeat', 'R_first_mouse_lag',
                  supersedes='R_first_mouse_while_lagging', requires_received_focus_turn=True):
            key(0x52, .3)
            assert_pure_focus()
            # 49.5度仍在合法前下方；增大真实追赶差，不改机构速度/止挡或任何锁字段。
            inject(0, -150, interval=.08)
            key(0x52, .03)
            inject(4, 0, interval=.03)
            wait_idle(3)
        preset(60, 0)
        key(0x52, .4)
        assert_pure_focus()
        with case(batch, 'R_legal_moved_exit_follow', 'R_exit_legal', requires_received_focus_turn=True):
            # 明确留出实际R相机渲染时间；分析须核实真实INPUT和R中心位移，不能用注入记录代替。
            inject(0, -150, interval=.1)
            key(0x52, .03)
            wait_idle(3)
            value = probe('snapshot')
            assert 'station.focusLockPos=null' in value and 'station.lockedEntity=null' in value, '纯焦点退出被EO接管：' + value
    elif group == 'lag':
        preset(60, 0)
        with case(batch, 'manual_lead_then_hold', 'lag', dx=0, dy=400):
            inject(0, 400, interval=.03)
            wait_idle(3)
    elif group == 'zoom':
        preset(89.9, 0)
        zoom(12)
        try:
            with case(batch, 'zoom12_near_nadir', 'near_nadir', initial_pitch=89.9, initial_yaw=0,
                      dx=1, dy=0, expected_zoom=12):
                inject(1, 0, 60, .03)
                wait_idle(.5)
            preset(85, 0)
            with case(batch, 'zoom12_cross_nadir', 'zoom_down', dx=0, dy=2, expected_zoom=12):
                inject(0, 2, 90, .03)
                wait_idle(.5)
            with case(batch, 'zoom12_R_quick', 'R_quick', expected_zoom=12):
                key(0x52, .3)
                key(0x52, .3)
                wait_idle(.5)
        finally:
            zoom(1)
    elif group == 'all':
        for name in ('nadir', 'horizontal', 'loops', 'focus', 'lag', 'zoom', 'eo'):
            run(batch, name)
    else:
        raise ValueError(group)
    mark(f'fixedref:{batch}:group_{group}:complete')


def shutdown():
    state = json.loads((ROOT/'active-run.json').read_text(encoding='utf-8')) if (ROOT/'active-run.json').exists() else {'batch': None, 'manifest': 'initial-manifest.json'}
    prefix = f'{state["batch"]}-' if state['batch'] else ''
    command('rvpopticaldiag mark fixedref:all_complete', 'rvpopticaldiag off')
    snapshot(prefix+'final-snapshot')
    before = json.loads((ROOT / state['manifest']).read_text(encoding='utf-8'))
    previous = re.search(r'options.pauseOnLostFocus=(true|false)', before['original_runtime']).group(1)
    probe('autoPause', previous)
    final = config_manifest()
    (ROOT / (prefix+'final-config-sha256.json')).write_text(json.dumps(final, ensure_ascii=False, indent=2), encoding='utf-8')
    differences = {path: [value, final.get(path)] for path, value in before['config_sha256'].items() if final.get(path) != value}
    (ROOT / (prefix+'config-comparison.json')).write_text(json.dumps(differences, ensure_ascii=False, indent=2), encoding='utf-8')
    handle = target()
    USER.PostMessageW(handle, 0x0010, 0, 0)
    print('已请求正常关闭客户端；本轮配置差异：' + json.dumps(differences, ensure_ascii=False), flush=True)


if __name__ == '__main__':
    mode = sys.argv[1]
    if mode == 'compile':
        subprocess.run([str(JDK/'javac.exe'), '--add-modules', 'jdk.jdi', '-encoding', 'UTF-8', '-d', str(HERE),
                        str(HERE/'OpticalFixedReferenceProbe.java')], check=True)
    elif mode == 'load':
        print(probe('loadWorld', 'RVP-optical-20261211', timeout=120))
    elif mode == 'prepare':
        parser = argparse.ArgumentParser()
        parser.add_argument('batch', nargs='?')
        parser.add_argument('--resume', action='store_true')
        options = parser.parse_args(sys.argv[2:])
        prepare(options.batch, options.resume)
    elif mode == 'run':
        run(sys.argv[2], sys.argv[3])
    elif mode == 'preset':
        preset(float(sys.argv[2]), float(sys.argv[3]))
    elif mode == 'probe':
        print(probe(*sys.argv[2:]))
    elif mode == 'command':
        print(command(*sys.argv[2:]))
    elif mode == 'key':
        key(int(sys.argv[2], 0))
    elif mode == 'capture':
        print(capture(sys.argv[2]))
    elif mode == 'click':
        click(int(sys.argv[2]), int(sys.argv[3]))
    elif mode == 'mouse':
        inject(int(sys.argv[2]), int(sys.argv[3]), int(sys.argv[4]) if len(sys.argv)>4 else 1)
    elif mode == 'shutdown':
        shutdown()
    else:
        raise ValueError(mode)
