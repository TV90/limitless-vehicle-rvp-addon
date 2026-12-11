"""分别验收中心视线、完整画面与机械状态；期望从独立GameRenderer逆矩阵和几何构造取得。"""
import argparse
import datetime
import hashlib
import json
import math
import pathlib
import re
import sys

HERE = pathlib.Path(__file__).resolve().parent
ROOT = HERE.parent
PROJECT = HERE.parents[2]
LOG = PROJECT/'run/client_1/logs/rvp_optical_sight_debug.log'


def scalar(row, name, default=None):
    found = re.search(r'\b'+re.escape(name)+r'=([-+\d.Ee]+)', row)
    return float(found.group(1)) if found else default


def vector(row, name):
    found = re.search(r'\b'+re.escape(name)+r'=\(([^)]+)\)', row)
    return tuple(map(float, found.group(1).split(','))) if found else None


def dot(a, b): return sum(x*y for x, y in zip(a, b))
def cross(a, b): return a[1]*b[2]-a[2]*b[1], a[2]*b[0]-a[0]*b[2], a[0]*b[1]-a[1]*b[0]
def add(a, b): return tuple(x+y for x, y in zip(a, b))
def sub(a, b): return tuple(x-y for x, y in zip(a, b))
def scale(a, s): return tuple(x*s for x in a)
def length(a): return math.sqrt(dot(a, a))
def unit(a): return scale(a, 1/length(a))
def wrap(a): return (a+180)%360-180
def angle(a, b): return math.degrees(math.acos(max(-1, min(1, dot(unit(a), unit(b))))))


def direction(pitch, yaw):
    p, y = map(math.radians, (pitch, yaw))
    return -math.sin(y)*math.cos(p), -math.sin(p), math.cos(y)*math.cos(p)


def matrix_axes(row):
    # 仅依据最终事件值，按Forge GameRenderer的Z/X/Y视图矩阵取逆，不调用生产拆角或姿态工具。
    p, y, r = (math.radians(-scalar(row, key)) for key in ('event_pitch', 'event_yaw', 'event_roll'))
    y -= math.pi
    def apply(v):
        a, b, c = v[0]*math.cos(r)-v[1]*math.sin(r), v[0]*math.sin(r)+v[1]*math.cos(r), v[2]
        a, b, c = a, b*math.cos(p)-c*math.sin(p), b*math.sin(p)+c*math.cos(p)
        return a*math.cos(y)+c*math.sin(y), b, -a*math.sin(y)+c*math.cos(y)
    return tuple(apply(v) for v in ((0, 0, -1), (0, 1, 0), (1, 0, 0)))


def quaternion_rotate(q, v):
    xyz, w = q[:3], q[3]
    twice = scale(cross(xyz, v), 2)
    return add(v, add(scale(twice, w), cross(xyz, twice)))


def rotation_between(a, b, v):
    # Rodrigues公式；没有复制生产shortestRotation四元数实现。
    a, b = unit(a), unit(b)
    c = dot(a, b)
    if c < -1 + 1e-12:
        # 本轮正常扫描不会出现此分支；R反向平局须在L1独立覆盖。
        raise ValueError('相邻方向正反平局，不能静默选择任意轴')
    k = cross(a, b)
    return add(v, add(cross(k, v), scale(cross(k, cross(k, v)), 1/(1+c))))


def signed_twist(a, b, forward):
    a = unit(sub(a, scale(forward, dot(a, forward))))
    b = unit(sub(b, scale(forward, dot(b, forward))))
    return math.degrees(math.atan2(dot(forward, cross(a, b)), dot(a, b)))


def canonical_up(row, forward):
    q = tuple(map(float, re.search(r'\bbase_rotation_xyzw=([^ ]+)', row).group(1).split(',')))
    local = quaternion_rotate((-q[0], -q[1], -q[2], q[3]), forward)
    # Q0=Rx(90)将相机上轴Y映射到Z；由局部D到f的最短Rodrigues旋转生成独立期望。
    up = rotation_between((0, -1, 0), local, (0, 0, 1))
    return quaternion_rotate(q, up), 1-local[1]


def focus(row):
    return re.search(r'\bfocus=(.*?)(?: manual_active=| zoom=)', row).group(1)


def active(row):
    return 'manual_active=true' in row


def view_pitch(row): return scalar(row, 'view_branch_pitch')
def view_yaw(row): return scalar(row, 'view_branch_yaw')


def metrics(plan, rows, limits):
    cameras = [r for r in rows if 'stage=CAMERA_LOWEST ' in r and ' fov=' in r]
    ticks = [r for r in rows if 'stage=TICK_END ' in r and ' fov=' in r]
    inputs = [r for r in rows if 'stage=INPUT ' in r and ' fov=' in r and
              (scalar(r, 'yaw_input') or scalar(r, 'pitch_input'))]
    focus_inputs = [r for r in inputs if focus(r)!='null']
    if not cameras or not ticks:
        return {'error': '没有足够最终相机或逻辑刻样本'}
    axes = [matrix_axes(r) for r in cameras]
    focus_axes = [a for r, a in zip(cameras, axes) if focus(r)!='null']
    manual = [(r, a) for r, a in zip(cameras, axes) if active(r)]
    manual_ticks = [r for r in ticks if active(r)]
    phase = []
    phase_drift = []
    segment_phase = None
    safety = []
    manual_ray_error = []
    tracking = []
    for row, (f, up, right) in zip(cameras, axes):
        if not active(row):
            segment_phase = None
            continue
        can_up, denominator = canonical_up(row, f)
        value = signed_twist(can_up, up, f)
        phase.append(value)
        if segment_phase is None:
            segment_phase = value
        phase_drift.append(abs(wrap(value-segment_phase)))
        safety.append(denominator)
        manual_ray_error.append(angle(f, vector(row, 'view_request')))
        # 机构有自己独立的插值。这里仅报告差值，不把显示/机械不相同误判为中心跳转。
        t = scalar(row, 'partial')
        p = scalar(row, 'previous_pitch')*(1-t)+scalar(row, 'actual_pitch')*t
        y = scalar(row, 'previous_yaw')*(1-t)+scalar(row, 'actual_yaw')*t
        tracking.append(angle(f, direction(p, y)))
    optical_physical_error = []
    optical_native_error = []
    for row in manual_ticks:
        p, y, _ = tuple(map(float, re.search(r'\blogical_camera=([^ ]+)', row).group(1).split(',')))
        optical_physical_error.append(angle(direction(p, y), direction(scalar(row, 'actual_pitch'), scalar(row, 'actual_yaw'))))
        optical_native_error.append(angle(direction(p, y), vector(row, 'actual_world_direction')))
    # Debug与ScopeTransition的END订阅均为LOWEST；本批日志前者先读到本体Mth查表相机，后者才用完整四元数修正。
    # 刻末诊断可能先于修正，不能把约0.006度的查表量化误当显示耦合。最终渲染快照另作更严格的物理方向核验。
    rendered_logical_physical_error = []
    for row, unused_axes in manual:
        p, y, _ = tuple(map(float, re.search(r'\blogical_camera=([^ ]+)', row).group(1).split(',')))
        rendered_logical_physical_error.append(angle(direction(p, y), direction(scalar(row, 'actual_pitch'), scalar(row, 'actual_yaw'))))
    twists = []
    for a, b in zip(axes, axes[1:]):
        twists.append(signed_twist(rotation_between(a[0], b[0], a[1]), b[1], b[0]))
    request_dots = []
    request_deltas = []
    first_input_tracking = []
    pending = {}
    shown = None
    for row in rows:
        if 'stage=CAMERA_LOWEST ' in row and ' fov=' in row:
            shown = matrix_axes(row)
        elif 'stage=INPUT ' in row and active(row) and shown:
            dx, dy = scalar(row, 'yaw_input'), scalar(row, 'pitch_input')
            if dx or dy:
                pending[int(scalar(row, 'input_id'))] = (row, shown, dx, dy)
        elif 'stage=INPUT_ROUTE ' in row and active(row):
            value = pending.pop(int(scalar(row, 'input_id')), None)
            if value:
                before, view, dx, dy = value
                delta = sub(vector(row, 'view_request'), vector(before, 'view_request'))
                wanted = sub(scale(view[2], dx), scale(view[1], dy))
                if length(delta)>1e-8:
                    request_dots.append(dot(unit(delta), unit(wanted)))
                    request_deltas.append(angle(vector(row, 'view_request'), vector(before, 'view_request')))
                    first_input_tracking.append(angle(vector(before, 'view_request'),
                                                      direction(scalar(before, 'actual_pitch'), scalar(before, 'actual_yaw'))))
    pitch = [scalar(r, 'actual_pitch') for r in ticks]
    yaw = [scalar(r, 'actual_yaw') for r in ticks]
    branch_p = [view_pitch(r) for r in manual_ticks]
    branch_y = [view_yaw(r) for r in manual_ticks]
    pstep = [b-a for a, b in zip(pitch, pitch[1:])]
    ystep = [wrap(b-a) for a, b in zip(yaw, yaw[1:])]
    bstep = [b-a for a, b in zip(branch_p, branch_p[1:])]
    body = [tuple(map(float, re.search(r'\bvehicle_angles=([^ ]+)', r).group(1).split(','))) for r in ticks]
    positions = [list(value) for value in sorted(set(vector(r, 'vehicle_position') for r in ticks))]
    result = {
        'kind': plan['kind'], 'camera_frames': len(cameras), 'manual_camera_frames': len(manual),
        'ticks': len(ticks), 'nonzero_inputs': len(inputs),
        'actual_received_nonzero_input_callbacks': len(inputs),
        'actual_received_focus_input_callbacks': len(focus_inputs),
        'actual_received_mouse_total': {'yaw': sum(scalar(r, 'yaw_input') for r in inputs),
                                        'pitch': sum(scalar(r, 'pitch_input') for r in inputs)},
        'max_focus_direction_displacement_degrees': max((angle(focus_axes[0][0], a[0]) for a in focus_axes), default=0),
        'focus_values': sorted(set(focus(r) for r in cameras)),
        'zoom_values': sorted(set(scalar(r, 'zoom') for r in cameras)),
        'max_frame_forward_up_right_degrees': [max((angle(a[i], b[i]) for a, b in zip(axes, axes[1:])), default=0) for i in range(3)],
        'max_frame_axial_twist_degrees': max(map(abs, twists), default=0),
        'max_logged_axes_matrix_distance': max(length(sub(a, vector(r, name))) for r, aa in zip(cameras, axes)
                                               for a, name in zip(aa, ('screen_forward', 'screen_up', 'screen_right'))),
        'max_manual_request_ray_error_degrees': max(manual_ray_error, default=None),
        'max_manual_fixed_twist_drift_degrees': max(phase_drift, default=None),
        'min_manual_safety_denominator': min(safety, default=None),
        'max_manual_physical_tracking_error_degrees': max(tracking, default=None),
        'final_manual_physical_tracking_error_degrees': tracking[-1] if tracking else None,
        'max_logic_camera_physical_error_degrees': max(optical_physical_error, default=None),
        'logic_camera_tick_snapshot_semantics': '刻末诊断可能先于ScopeTransition修正；包含本体Mth查表量化，按0.01度检查；最终渲染快照另按0.003度检查',
        'max_tick_snapshot_logic_native_error_degrees': max(optical_native_error, default=None),
        'max_render_snapshot_logic_precise_physical_error_degrees': max(rendered_logical_physical_error, default=None),
        'min_input_screen_request_dot': min(request_dots, default=None), 'moving_input_samples': len(request_dots),
        'max_input_request_delta_degrees': max(request_deltas, default=None),
        'first_moving_input_tracking_error_degrees': first_input_tracking[0] if first_input_tracking else None,
        'mouse_yaw_range': [min((scalar(r, 'yaw_input') for r in inputs), default=0), max((scalar(r, 'yaw_input') for r in inputs), default=0)],
        'mouse_pitch_range': [min((scalar(r, 'pitch_input') for r in inputs), default=0), max((scalar(r, 'pitch_input') for r in inputs), default=0)],
        'actual_pitch_start_end': [pitch[0], pitch[-1]], 'actual_pitch_range': [min(pitch), max(pitch)],
        'actual_yaw_start_end': [yaw[0], yaw[-1]],
        'max_tick_pitch_step': max(map(abs, pstep), default=0), 'max_tick_yaw_step': max(map(abs, ystep), default=0),
        'view_branch_pitch_start_end': [branch_p[0], branch_p[-1]] if branch_p else None,
        'view_branch_pitch_range': [min(branch_p), max(branch_p)] if branch_p else None,
        'view_branch_yaw_travel_degrees': sum(wrap(b-a) for a, b in zip(branch_y, branch_y[1:])),
        'min_max_tick_view_pitch_step': [min(bstep, default=0), max(bstep, default=0)],
        'max_body_degrees': max(abs(v) for value in body for v in value), 'positions': positions,
        'first_axes': axes[0], 'last_axes': axes[-1],
        'endpoint_forward_up_right_error_degrees': [angle(axes[0][i], axes[-1][i]) for i in range(3)],
    }
    # R交接独立检查：前一R画面经必要最短中心转动，与第一手动画面的上/右轴比较。
    exits = []
    for index in range(1, len(cameras)):
        if focus(cameras[index-1])!='null' and focus(cameras[index])=='null' and active(cameras[index]):
            old, new = axes[index-1], axes[index]
            if plan['kind']=='R_exit_outside':
                before = old[0]
                target_yaw = math.degrees(math.atan2(-before[0], before[2]))
                expected_f = direction(limits['x_rot_min'], target_yaw)
            else:
                expected_f = old[0]
            expected_up = rotation_between(old[0], expected_f, old[1])
            expected_right = rotation_between(old[0], expected_f, old[2])
            following = [a for r, a in zip(cameras[index:], axes[index:]) if active(r)]
            exits.append({'center_correction_degrees': angle(old[0], new[0]),
                          'projection_center_error_degrees': angle(expected_f, new[0]),
                          'projection_up_error_degrees': angle(expected_up, new[1]),
                          'projection_right_error_degrees': angle(expected_right, new[2]),
                          'post_exit_forward_up_right_drift_degrees': [max(angle(new[i], a[i]) for a in following) for i in range(3)]})
    result['R_exits'] = exits
    # 逻辑刻提交后的第一输入须立刻从当前完整请求起步，不能reset到机构。
    result['first_moving_input_dot'] = request_dots[0] if request_dots else None
    return result


def quantization_proof(chunks, destination, batch):
    """将订阅时机与查表量化的真实数据证据单独保存，不能只靠放宽阈值消除报错。"""
    tick = []
    render = []
    for rows, end in chunks.values():
        for row in rows:
            if not active(row) or ' logical_camera=' not in row:
                continue
            if 'stage=TICK_END ' not in row and 'stage=CAMERA_LOWEST ' not in row:
                continue
            p, y, unused_roll = map(float, re.search(r'\blogical_camera=([^ ]+)', row).group(1).split(','))
            logical = direction(p, y)
            sample = {'logical_camera_pitch_yaw': [p, y],
                      'actual_pitch_yaw': [scalar(row, 'actual_pitch'), scalar(row, 'actual_yaw')],
                      'logical_vs_native_worldVec_degrees': angle(logical, vector(row, 'actual_world_direction')),
                      'logical_vs_precise_geometry_degrees': angle(logical, direction(scalar(row, 'actual_pitch'), scalar(row, 'actual_yaw'))),
                      'native_worldVec': vector(row, 'actual_world_direction')}
            (tick if 'stage=TICK_END ' in row else render).append(sample)
    def summarize(values):
        return {'samples': len(values),
                'max_logic_vs_native_worldVec_degrees': max((v['logical_vs_native_worldVec_degrees'] for v in values), default=None),
                'max_logic_vs_precise_geometry_degrees': max((v['logical_vs_precise_geometry_degrees'] for v in values), default=None),
                'worst_precise_sample': max(values, key=lambda v: v['logical_vs_precise_geometry_degrees']) if values else None}
    early, late = summarize(tick), summarize(render)
    proof = {'batch': batch, 'tick_snapshot': early, 'final_render_snapshot': late,
             'source_chain': ['LocalVehiclePlayer.cameraAimWith -> RotatableUnit.worldRot -> worldVec -> VectorUtil.rotToVec -> Mth.sin/cos',
                              'RVP_OpticalSightDebug.onClientTick END/LOWEST 与 RVP_ClientScopeTransition.onClientTick END/LOWEST 同优先级，未保证先后',
                              'RVP_OrdinarySightView.update 在后续订阅中用完整四元数修正逻辑相机'],
             'native_trig_table_samples': 65536, 'single_axis_cell_degrees': 360/65536,
             'two_axis_cell_norm_degrees': math.sqrt(2)*360/65536,
             'early_tick_tolerance_degrees': .01, 'final_render_tolerance_degrees': .003,
             'interpretation': '以真实tick对查表方向和真实render对精确方向分别吻合作为时机/量化证据；早期0.01度阈值不能替代最终更严格检查'}
    proof['quantization_and_order_confirmed_for_batch'] = bool(tick and render and
        early['max_logic_vs_native_worldVec_degrees']<.00003 and early['max_logic_vs_precise_geometry_degrees']<.01 and
        late['max_logic_vs_precise_geometry_degrees']<.003)
    destination.write_text(json.dumps(proof, ensure_ascii=False, indent=2), encoding='utf-8')
    return proof


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('log', nargs='?', type=pathlib.Path, default=LOG)
    parser.add_argument('--batch')
    options = parser.parse_args()
    if options.batch is None and (ROOT/'active-run.json').exists():
        options.batch = json.loads((ROOT/'active-run.json').read_text(encoding='utf-8')).get('batch')
    if options.batch is not None and not re.fullmatch(r'[A-Za-z0-9_-]+', options.batch):
        raise ValueError('batch格式非法')
    prefix = options.batch+'-' if options.batch else ''
    lines = options.log.read_text(encoding='utf-8', errors='replace').splitlines()
    starts = {}
    start_times = {}
    chunks = {}
    chunk_times = {}
    session_clock = None
    for index, row in enumerate(lines):
        if 'stage=SESSION_BEGIN ' in row:
            utc = re.search(r'\butc=([^ ]+)', row)
            if utc:
                session_clock = datetime.datetime.fromisoformat(utc.group(1).replace('Z', '+00:00')).timestamp()-scalar(row, 'elapsed_ns')/1e9
        found = re.search(r'\btext=fixedref:([^:]+):([^:]+):(start|end|invalid)', row)
        if not found:
            continue
        batch, name, phase = found.groups()
        if options.batch is not None and batch!=options.batch:
            continue
        key = batch + '-' + name
        if phase=='start':
            starts[key] = index
            start_times[key] = session_clock+scalar(row, 'elapsed_ns')/1e9 if session_clock is not None else None
        elif key in starts:
            chunks[key] = (lines[starts.pop(key):index], phase)
            chunk_times[key] = (start_times.pop(key), session_clock+scalar(row, 'elapsed_ns')/1e9 if session_clock is not None else None)
    manifest_path = ROOT/(prefix+'manifest.json') if options.batch else ROOT/'initial-manifest.json'
    if not manifest_path.exists():
        manifest_path = ROOT/'initial-manifest.json'
    initial = json.loads(manifest_path.read_text(encoding='utf-8'))
    limits = initial['stations']['sighting_system']
    cases = {}
    selected_plans = {}
    failures = []
    excluded = []
    old_failures_path = ROOT/'first-client/assessment.json'
    old_failures = json.loads(old_failures_path.read_text(encoding='utf-8')).get('failures', []) if old_failures_path.exists() else []
    mouse_events = []
    if (ROOT/'automation-events.jsonl').exists():
        for line in (ROOT/'automation-events.jsonl').read_text(encoding='utf-8').splitlines():
            try:
                value = json.loads(line)
            except json.JSONDecodeError:
                continue
            if value.get('kind')=='mouse':
                value['epoch'] = datetime.datetime.fromisoformat(value['utc']).timestamp()
                mouse_events.append(value)
    def require(ok, name, reason):
        if not ok:
            failures.append({'case': name, 'reason': reason})
    for path in sorted(ROOT.glob('*-case.json')):
        plan = json.loads(path.read_text(encoding='utf-8'))
        name = plan['batch']+'-'+plan['name']
        if options.batch is not None and plan['batch']!=options.batch:
            excluded.append({'case': name, 'reason': f'先前构建/批次，不计入{options.batch}最终实机结果',
                             'prior_failures': [v['reason'] for v in old_failures if v['case']==name],
                             'source_case_file': path.name, 'original_client_evidence': 'first-client/'})
            continue
        selected_plans[name] = plan
        if name not in chunks:
            require(False, name, '未形成完整原始标记段')
            continue
        rows, end = chunks[name]
        m = metrics(plan, rows, limits)
        cases[name] = m
        require(plan.get('completed') is True and end=='end', name, '脚本标记为无效或未完成；需新batch重跑，原件保留')
        if 'error' in m:
            require(False, name, m['error'])
            continue
        kind = plan['kind']
        lo, hi = chunk_times[name]
        injected = [v for v in mouse_events if lo is not None and hi is not None and lo<=v['epoch']<=hi]
        m['injected_Win32_mouse_events'] = len(injected)
        m['injected_Win32_mouse_total'] = {'yaw': sum(v['dx'] for v in injected), 'pitch': sum(v['dy'] for v in injected)}
        m['input_delivery_semantics'] = 'Win32注入和实际handlePlayerTurn非零回调分别记录；操作系统可合并事件，注入记录不能代替实际收到'
        if injected and m['actual_received_nonzero_input_callbacks']==0:
            m['input_delivery_observation'] = '有真实Win32注入，但本段没有收到非零观瞄输入；只验该段实际发生的静止/R交接，不声称完成了计划鼠标移动'
        else:
            m['input_delivery_observation'] = '以实际收到的观瞄回调和最终画面轨迹作为移动验收依据'
        if plan.get('requires_received_focus_turn'):
            require(m['actual_received_focus_input_callbacks']>0 and m['max_focus_direction_displacement_degrees']>10,
                    name, '未实际收到足够R内输入/未产生计划中心位移，不能用注入记录代替')
        snapshot_path = ROOT/(name+'-snapshot.txt')
        if snapshot_path.exists():
            value = re.search(r'^station.lockedEntity=(.*)$', snapshot_path.read_text(encoding='utf-8'), re.MULTILINE)
            m['host_locked_entity_after'] = value.group(1) if value else 'unobserved'
        else:
            m['host_locked_entity_after'] = 'unobserved'
        m['mechanical_follow_required'] = plan.get('mechanical_follow_required', True)
        if 'expected_zoom' in plan:
            require(m['zoom_values']==[float(plan['expected_zoom'])], name, '没有处在计划倍率')
        require(m['camera_frames']>5 and m['ticks']>3, name, '最终相机/逻辑刻采样不足')
        require(m['max_body_degrees']<1e-6 and m['positions']==[[.5, 40., .5]], name, '水平固定机体条件不成立')
        require(m['max_logged_axes_matrix_distance']<1e-5, name, '独立矩阵与最终屏幕三轴不一致')
        require(m['actual_pitch_range'][0]>=limits['x_rot_min']-1e-4 and
                m['actual_pitch_range'][1]<=limits['x_rot_max']+1e-4, name, '实际机构超出既有俯仰范围')
        require(m['max_tick_pitch_step']<=limits['x_rot_speed']+.001 and
                m['max_tick_yaw_step']<=limits['y_rot_speed']+.001, name, '单个逻辑刻超过既有机械预算')
        if m['manual_camera_frames']:
            require(m['max_manual_request_ray_error_degrees']<.003, name, '最终画面中心不等于独立接受请求')
            require(m['max_manual_fixed_twist_drift_degrees']<.003, name, '同手动段固定朝向发生漂移')
            require(m['min_manual_safety_denominator']>=1-math.cos(math.pi/4)-1e-5, name, '显示请求进入奇异点安全余量以外')
            if m['max_logic_camera_physical_error_degrees'] is not None:
                require(m['max_logic_camera_physical_error_degrees']<.01, name, '早期刻末逻辑快照误差超过本体查表量化范围')
            if m['max_render_snapshot_logic_precise_physical_error_degrees'] is not None:
                require(m['max_render_snapshot_logic_precise_physical_error_degrees']<.003, name, '最终渲染阶段逻辑相机被显示视线带离精确物理方向')
        if kind in ('down', 'stop_hold', 'reverse', 'upper_stop', 'near_nadir', 'circle', 'closed', 'diagonal', 'large_stop', 'lag', 'first_mouse', 'first_mouse_inward', 'zoom_down'):
            require(m['focus_values']==['null'], name, '手动测试被焦点锁介入')
            require(m['manual_camera_frames']==m['camera_frames'], name, '手动画面退回旧路径')
            if m['min_input_screen_request_dot'] is not None and kind!='large_stop':
                require(m['min_input_screen_request_dot']>-.001, name, '手动请求与当前屏幕输入方向反向')
        if kind=='down':
            require(abs(m['view_branch_pitch_start_end'][0]-60)<.03 and
                    abs(m['view_branch_pitch_start_end'][1]-limits['x_rot_max'])<.002, name, '没有同向越过正下方到原俯仰止挡')
            require(m['min_max_tick_view_pitch_step'][0]>=-.001, name, '持续同号俯仰出现折返')
            require(m['mouse_pitch_range'][0]>0 and max(map(abs, m['mouse_yaw_range']))<1e-5, name, '过底段混入反向或横向输入')
            require(m['max_frame_axial_twist_degrees']<.01, name, '过底出现绕中心摆正')
            require(m['last_axes'][1][1]<-.85, name, '允许的后视倒置被自动消除')
        if kind in ('stop_hold', 'large_stop'):
            require(abs(m['view_branch_pitch_start_end'][1]-limits['x_rot_max'])<.002, name, '向外输入绕过止挡')
        if kind=='stop_hold':
            require(max(m['endpoint_forward_up_right_error_degrees'])<.003, name, '压止挡仍移动/累计画面')
        if kind=='reverse':
            first, last = m['view_branch_pitch_start_end']
            require(last<first-.01 if plan['bound']=='max' else last>first+.01, name, '反向小输入未立即离开止挡')
        if kind=='upper_stop':
            require(abs(m['view_branch_pitch_start_end'][1]-limits['x_rot_min'])<.002, name, '上方机械止挡失效')
        if kind=='zoom_down':
            require(m['view_branch_pitch_start_end'][0]<90 and m['view_branch_pitch_start_end'][1]>95,
                    name, '高倍率没有持续同向越过正下方')
            require(m['min_max_tick_view_pitch_step'][0]>=-.001 and m['max_frame_axial_twist_degrees']<.01,
                    name, '高倍率过底发生折返或绕轴摆正')
        if kind=='near_nadir':
            require(m['max_frame_axial_twist_degrees']<.5, name, '正下方横移仍有快速绕轴滚动')
            require(max(m['max_frame_forward_up_right_degrees'])<3, name, '小输入出现画面跳转')
            require(m['moving_input_samples']>10 and m['min_input_screen_request_dot']>.98, name, '横移中心未持续沿屏幕同侧')
        if kind=='circle':
            require(m['view_branch_yaw_travel_degrees']*plan['side']>359.7, name, '没有通过真实鼠标完成偏航整圈')
        if kind in ('circle', 'closed'):
            require(m['endpoint_forward_up_right_error_degrees'][0]<.15 and
                    max(m['endpoint_forward_up_right_error_degrees'][1:])<.25, name, '闭环回到同视线附近后画面仍歪斜')
        if kind=='R_entry':
            require('null' in m['focus_values'] and len(m['focus_values'])>1, name, '没有真实开启R')
            require(max(m['max_frame_forward_up_right_degrees'])<1, name, 'R进入产生新增画面跳变')
        if kind=='R_outside_prepare':
            require(any(a[0][1]>.55 for a in (matrix_axes(r) for r in rows if 'stage=CAMERA_LOWEST ' in r)),
                    name, '没有将真实R画面推入上方超限区域')
            require(m['focus_values'][-1]!='null' or len(m['focus_values'])>1, name, '没有建立用于超限退出的R焦点')
        if kind=='R_quick':
            require('null' in m['focus_values'] and len(m['focus_values'])>1, name, '快速R往返没有实际开启和解除焦点')
            require(max(m['max_frame_forward_up_right_degrees'])<1, name, '快速R往返出现新增跳变')
        if kind.startswith('R_exit'):
            require(len(m['R_exits'])==1, name, '没有取得R到手动画面的相邻帧交接')
            for exit in m['R_exits']:
                require(max(exit['projection_center_error_degrees'], exit['projection_up_error_degrees'],
                            exit['projection_right_error_degrees'])<.01, name, 'R退出没有保持完整姿态/只旋转必要中心差')
                require(max(exit['post_exit_forward_up_right_drift_degrees'])<.003, name, 'R退出后机构追赶或旧衰减把画面拉回')
            if kind in ('R_exit_legal', 'R_exit_outside'):
                m['R_legal_coverage'] = ('moved_focus_exit_with_received_turn' if m['actual_received_focus_input_callbacks'] else
                                         'simple_legal_exit_without_received_turn')
                require(m['host_locked_entity_after']=='null', name, '纯焦点退出被原实体锁接管，不能作为机械追赶验收')
                require(m['final_manual_physical_tracking_error_degrees'] is not None and
                        m['final_manual_physical_tracking_error_degrees']<.03, name, '原机构没有追到合法手动目标')
            if kind=='R_exit_EO_conversion':
                require(m['host_locked_entity_after'] not in ('null', 'unobserved'), name, '没有重现真实EO实体转换提前return')
                require(m['mechanical_follow_required'] is False, name, 'EO转换段应保留原实体锁控制优先级')
        if kind in ('first_mouse', 'first_mouse_inward'):
            require(m['first_moving_input_dot'] is not None and m['first_moving_input_dot']>0,
                    name, 'R退出后首个输入没有从当前完整画面接续')
            require(max(m['max_frame_forward_up_right_degrees'])<1, name, 'R退出后小输入引发大幅画面跳转')
        if kind=='R_first_mouse_lag':
            require(m['first_moving_input_tracking_error_degrees'] is not None and
                    m['first_moving_input_tracking_error_degrees']>3, name, '第一下鼠标时机构已追上，无法覆盖首次重置风险')
            require(m['first_moving_input_dot'] is not None and m['first_moving_input_dot']>.98 and
                    m['max_input_request_delta_degrees']<1, name, '退出R后第一下小输入没有从当前完整姿态接续')
        if kind=='lag':
            require(m['max_manual_physical_tracking_error_degrees']>3, name, '没有制造显示/机构分离，无法覆盖追赶回拉')
            # 输入仅一次；第一次改变后，所有后续静止画面须保持一致。
            manual_rows = [r for r in rows if 'stage=CAMERA_LOWEST ' in r and active(r)]
            after_input = [r for r in manual_rows if scalar(r, 'last_input')==max(scalar(v, 'last_input') for v in manual_rows)]
            after_axes = [matrix_axes(r) for r in after_input]
            drift = max(angle(after_axes[0][i], a[i]) for a in after_axes for i in range(3))
            m['after_input_max_pose_drift_degrees'] = drift
            require(drift<.003, name, '实际机构继续追赶时拉动了静止手动画面')
        print(name, json.dumps(m, ensure_ascii=False), flush=True)
    # 仅替换确证无效的初态段：新段必须预置/行为全部通过，旧段只能因同一个预置未成立而失败。
    # 任何旧生产行为失败均保留为失败，不能靠supersedes字段静默跳过。
    fixture_reason = '第一下鼠标时机构已追上，无法覆盖首次重置风险'
    for new_name, plan in selected_plans.items():
        if not plan.get('supersedes') or new_name not in cases:
            continue
        old_name = plan['supersedes']
        if old_name not in cases:
            old_name = plan['batch']+'-'+old_name
        old_failures_here = [v for v in failures if v['case']==old_name]
        if (old_name in cases and cases[old_name].get('kind')=='R_first_mouse_lag' and cases[new_name].get('kind')=='R_first_mouse_lag'
                and not any(v['case']==new_name for v in failures) and old_failures_here
                and all(v['reason']==fixture_reason for v in old_failures_here)):
            excluded.append({'case': old_name, 'reason': 'invalid_fixture_precondition_not_met', 'replacement': new_name,
                             'original_failures': old_failures_here, 'original_metrics': dict(cases[old_name]),
                             'source_case_file': old_name+'-case.json'})
            failures = [v for v in failures if v['case']!=old_name]
            cases[old_name]['assessment_status'] = 'excluded_invalid_fixture'
            cases[old_name]['replaced_by'] = new_name
    valid_cases = {k: v for k, v in cases.items() if v.get('assessment_status')!='excluded_invalid_fixture'}
    proof = quantization_proof({k: v for k, v in chunks.items() if k in valid_cases},
                               ROOT/(prefix+'logical-camera-quantization-proof.json'), options.batch)
    summary = {'batch': options.batch, 'manifest': manifest_path.name,
               'manifest_sha256': hashlib.sha256(manifest_path.read_bytes()).hexdigest(),
               'cases': len(valid_cases), 'raw_cases': len(cases),
               'camera_frames': sum(m.get('camera_frames', 0) for m in valid_cases.values()),
               'ticks': sum(m.get('ticks', 0) for m in valid_cases.values()),
               'nonzero_inputs': sum(m.get('nonzero_inputs', 0) for m in valid_cases.values()),
               'pending_markers': sorted(starts), 'excluded_cases': len(excluded),
               'quantization_proof': prefix+'logical-camera-quantization-proof.json',
               'quantization_and_order_confirmed': proof['quantization_and_order_confirmed_for_batch'], 'failures': failures}
    (ROOT/(prefix+'client-metrics.json')).write_text(json.dumps(cases, ensure_ascii=False, indent=2), encoding='utf-8')
    (ROOT/(prefix+'excluded-cases.json')).write_text(json.dumps(excluded, ensure_ascii=False, indent=2), encoding='utf-8')
    (ROOT/(prefix+'assessment.json')).write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding='utf-8')
    print(json.dumps(summary, ensure_ascii=False, indent=2), flush=True)
    if failures:
        raise SystemExit(1)


if __name__=='__main__':
    main()
