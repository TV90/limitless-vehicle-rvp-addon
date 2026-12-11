"""保存本轮原件、源码和指纹；只复制到新的本地归档，不删除或移动工作区文件。"""
import hashlib
import json
import pathlib
import shutil
import subprocess
import zipfile

PROJECT = pathlib.Path(__file__).resolve().parents[3]
SOURCE = PROJECT / 'build/optical-fixed-reference-evidence'
DESTINATION = PROJECT / 'run/archives/2026-12-11/optical-fixed-reference'
DESTINATION.mkdir(parents=True, exist_ok=True)
if (DESTINATION / 'SHA256SUMS.json').exists():
    raise RuntimeError('已有完整归档，不覆盖原件')
shutil.copytree(SOURCE, DESTINATION, dirs_exist_ok=True, ignore=shutil.ignore_patterns('__pycache__'))
shutil.copytree(PROJECT / 'build/optical-fixed-reference-red', DESTINATION / 'red-results', dirs_exist_ok=True)
shutil.copy2(PROJECT / 'run/client_1/logs/rvp_optical_sight_debug.log', DESTINATION / 'client-optical-raw.log')
shutil.copy2(PROJECT / 'run/client_1/logs/latest.log', DESTINATION / 'client-final-latest.log')
paths = subprocess.check_output(['git', 'diff', '--name-only', '-z'], cwd=PROJECT).decode('utf-8').strip('\0').split('\0')
paths += ['src/test/java/org/ywzj/rvp/vehicle/RVP_ManualSightMathTest.java',
          'docs/实施记录/2026-12-11/固定翼独立手动画面与R交接验证.md']
for name in sorted(set(paths)):
    path = PROJECT / name
    if path.is_file():
        destination = DESTINATION / 'source' / name
        destination.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(path, destination)
subprocess.run(['git', 'diff', '--binary', '--output=' + str(DESTINATION / 'working-tree.patch')], cwd=PROJECT, check=True)
subprocess.run(['git', 'diff', '--cached', '--binary', '--output=' + str(DESTINATION / 'index-final.patch')], cwd=PROJECT, check=True)
jar = PROJECT / 'build/libs/ywzj_rvp-1.20.1-0.1.1_0.6.3.jar'
(DESTINATION / 'build-artifact').mkdir(exist_ok=True)
shutil.copy2(jar, DESTINATION / 'build-artifact' / jar.name)
manifest = json.loads((SOURCE / 'fixed_v2-manifest.json').read_text(encoding='utf-8'))
source_mismatches = {name: digest for name, digest in manifest['source_sha256'].items()
                     if hashlib.sha256((PROJECT / name).read_bytes()).hexdigest() != digest}
if source_mismatches:
    raise RuntimeError('已验证Java源码发生变化：' + str(source_mismatches))
baseline = json.loads((SOURCE / 'baseline/worktree-sha256.json').read_text(encoding='utf-8'))
index_hash = hashlib.sha256((PROJECT / '.git/index').read_bytes()).hexdigest()
if index_hash != baseline['.git/index']:
    raise RuntimeError('暂存区指纹变化')
config_baseline = json.loads((SOURCE / 'prelaunch-config-sha256.json').read_text(encoding='utf-8'))
config_changed = [name for name, digest in config_baseline.items()
                  if hashlib.sha256((PROJECT / name).read_bytes()).hexdigest() != digest]
if config_changed:
    raise RuntimeError('实例配置变化：' + str(config_changed))
integrity = {'index_unchanged': True, 'index_sha256': index_hash, 'tested_Java_sources_unchanged': True,
             'config_unchanged': True, 'config_files': len(config_baseline),
             'jar_sha256': hashlib.sha256(jar.read_bytes()).hexdigest()}
(DESTINATION / 'delivery-integrity.json').write_text(json.dumps(integrity, ensure_ascii=False, indent=2), encoding='utf-8')
readme = '''# 固定翼独立手动画面与R交接：本地证据

日期：2026-12-11。真实客户端为 run/client_1 的原J-16D第一站，水平固定机体、原地标，俯仰−20..150°、偏航−180..180°。配置只读，未修改；所有客户端操作由Win32输入/JDI场景准备脚本完成，未使用computer-use。

最终代码完整L1：356类2292条，0失败/错误/跳过，相机93条、固定参考数学13条。L2未运行。客户端最终批次fixed_v2共37个原始段，其中36个有效段、7820帧最终相机、3425逻辑刻、1605次实际收到非零输入，验收失败为0。客户端正常关闭，配置和原暂存区指纹保持一致。

## 最终结果

- [实施记录](source/docs/实施记录/2026-12-11/固定翼独立手动画面与R交接验证.md)：根因、改动、具体场景、测量精度和未验范围。
- [最终L1统计](l1-final-summary.json)、[最终L1报告](l1-final-report/index.html)、[最终完整构建日志](build-final-edge.log)。
- [最终实机验收](fixed_v2-assessment.json)、[逐段指标](fixed_v2-client-metrics.json)、[排除清单](fixed_v2-excluded-cases.json)。
- [配置对照](fixed_v2-config-comparison.json)、[交付完整性](delivery-integrity.json)、[批次源码及配置指纹](fixed_v2-manifest.json)。
- [逻辑相机量化与订阅时序证明](fixed_v2-logical-camera-quantization-proof.json)：早期tick与最终render分开核对，没有用放宽最终相机检查掩盖跳变。
- [真实输入事件](automation-events.jsonl)、[原始相机日志](client-optical-raw.log)、各段PNG和case JSON。
- [自动化说明](automation/README.md)及同目录脚本。正式扫描只发送真实鼠标/按键，不直接调用生产turn或写相机结果。
- [构建产物](build-artifact/ywzj_rvp-1.20.1-0.1.1_0.6.3.jar)。实机使用runClient开发类路径，源码指纹与最终构建一致。

## 保留的失败与无效初态

first-client保存前一构建的20段及真实R提前返回跳变失败，不计作最终代码通过。red-results保留旧代码7条关键回归和无通知清焦点2条更新顺序回归的红结果。fixed_v2原37段中一段首鼠标时机构已追上，预置不成立；只有加强后的替代段全部通过才将它排除，原始指标/失败原因仍保留。实际Win32注入与handlePlayerTurn收到回调分别统计，未收到的R移动不冒称已执行。

## 校验

SHA256SUMS.json包含归档原件的逐文件SHA-256。optical-fixed-reference-evidence.zip为完整本地副本，其SHA-256见同名.zip.sha256。归档只存本机，不进入Git提交或推送。源工作区、用户原始暂存区及实例配置未被覆盖。
'''
(DESTINATION / 'README.md').write_text(readme, encoding='utf-8')
files = sorted(path for path in DESTINATION.rglob('*') if path.is_file())
hashes = {path.relative_to(DESTINATION).as_posix(): hashlib.sha256(path.read_bytes()).hexdigest() for path in files}
(DESTINATION / 'SHA256SUMS.json').write_text(json.dumps(hashes, ensure_ascii=False, indent=2), encoding='utf-8')
archive = DESTINATION / 'optical-fixed-reference-evidence.zip'
with zipfile.ZipFile(archive, 'w', zipfile.ZIP_DEFLATED, compresslevel=6) as output:
    for name in [*hashes, 'SHA256SUMS.json']:
        output.write(DESTINATION / name, name)
digest = hashlib.sha256(archive.read_bytes()).hexdigest()
archive.with_suffix('.zip.sha256').write_text(digest + '  ' + archive.name + '\n', encoding='utf-8')
with zipfile.ZipFile(archive) as value:
    assert value.testzip() is None
    assert len(value.namelist()) == len(hashes) + 1
    for name, expected in hashes.items():
        if hashlib.sha256(value.read(name)).hexdigest() != expected:
            raise RuntimeError('ZIP内容指纹不符：' + name)
print(json.dumps({'archive': str(archive), 'files': len(hashes) + 1, 'bytes': archive.stat().st_size,
                  'sha256': digest, 'integrity': integrity}, ensure_ascii=False, indent=2))
