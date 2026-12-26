import json
from pathlib import Path
import subprocess
import zipfile
import argparse
import os

ROOT = Path(__file__).resolve().parent.parent
parser = argparse.ArgumentParser(description='仅在独立模拟器验证正式包覆盖升级，测试前会清除模拟器内本应用的数据。')
parser.add_argument('--serial', required=True)
parser.add_argument('--baseline-dir', type=Path, required=True)
args = parser.parse_args()
if not args.serial.startswith('emulator-'):
    parser.error('仅允许在独立模拟器运行')
SDK = Path(os.environ['ANDROID_HOME'])

WORK = ROOT / '.verification/signing-upgrade'
WORK.mkdir(parents=True, exist_ok=True)
ADB = [str(SDK / 'platform-tools/adb.exe'), '-s', args.serial]
ENV = os.environ.copy()
PROBE = 'cn.wyu.timetable.migrationprobe'
RUNNER = PROBE + '/' + PROBE + '.MigrationProbe'

def run(args, check=True):
    p = subprocess.run([str(a) for a in args], cwd=ROOT, env=ENV, capture_output=True, text=True, encoding='utf-8', errors='replace', timeout=90)
    if check and p.returncode:
        raise RuntimeError(p.stdout + p.stderr)
    return p

def sign(source, input_apk, output_apk):
    prefix = 'WYUTIMETABLE_' + source + '_'
    run([SDK / 'build-tools/35.0.1/apksigner.bat', 'sign', '--ks', ENV[prefix + 'STORE_FILE'],
         '--ks-key-alias', ENV[prefix + 'KEY_ALIAS'], '--ks-pass', 'env:' + prefix + 'STORE_PASSWORD',
         '--key-pass', 'env:' + prefix + 'KEY_PASSWORD', '--v4-signing-enabled', 'false',
         '--out', output_apk, input_apk])

def install(apk):
    p = run(ADB + ['install', '--no-incremental', '-r', str(apk)])
    assert 'Success' in p.stdout, p.stdout + p.stderr

def test(method, origin):
    p = run(ADB + ['shell', 'am', 'instrument', '-w', '-e', 'fixture-origin', origin,
                  '-e', 'action', 'seed' if method == 'seedBeforeUpgrade' else 'verify', RUNNER])
    (WORK / f'{origin}-{method}.log').write_text(p.stdout + p.stderr, encoding='utf-8')
    assert 'INSTRUMENTATION_RESULT: result=OK' in p.stdout, p.stdout + p.stderr

classes = WORK / 'probe-classes'
dex = WORK / 'probe-dex'
classes.mkdir(exist_ok=True)
dex.mkdir(exist_ok=True)
android_jar = SDK / 'platforms/android-36/android.jar'
run([Path(ENV['JAVA_HOME']) / 'bin/javac.exe', '--release', '8', '-encoding', 'UTF-8', '-classpath', android_jar,
     '-d', classes, ROOT / 'scripts/signing-upgrade-test/MigrationProbe.java'])
run([SDK / 'build-tools/35.0.1/d8.bat', '--min-api', '26', '--lib', android_jar, '--output', dex,
     classes / 'cn/wyu/timetable/migrationprobe/MigrationProbe.class'])
unsigned = WORK / 'probe-unsigned.apk'
run([SDK / 'build-tools/35.0.1/aapt.exe', 'package', '-f', '-M', ROOT / 'scripts/signing-upgrade-test/AndroidManifest.xml',
     '-I', android_jar, '-F', unsigned])
with zipfile.ZipFile(unsigned, 'a') as archive:
    archive.write(dex / 'classes.dex', 'classes.dex')
tests = WORK / 'probe-aligned.apk'
run([SDK / 'build-tools/35.0.1/zipalign.exe', '-f', '4', unsigned, tests])
for source in ['LEGACY', 'RELEASE']:
    sign(source, tests, WORK / f'tests-{source}.apk')
candidate = ROOT / 'app/build/outputs/apk/release/WyuTimetable-release-v-5-3-8.apk'
results = []
for version in ['5.3.5', '5.3.6', '5.3.7']:
    run(ADB + ['uninstall', PROBE], check=False)
    run(ADB + ['uninstall', 'cn.wyu.timetable'], check=False)
    install(args.baseline_dir / (version + '.apk'))
    run(ADB + ['shell', 'am', 'start', '-W', '-n', 'cn.wyu.timetable/.MainActivity'])
    install(WORK / ('tests-LEGACY.apk' if version == '5.3.5' else 'tests-RELEASE.apk'))
    test('seedBeforeUpgrade', version)
    # The target app must remain installed here; only the test runner changes certificates.
    run(ADB + ['shell', 'am', 'force-stop', 'cn.wyu.timetable'])
    install(candidate)
    run(ADB + ['uninstall', PROBE])
    install(WORK / 'tests-RELEASE.apk')
    run(ADB + ['shell', 'am', 'start', '-W', '-n', 'cn.wyu.timetable/.MainActivity'])
    test('verifyAfterUpgrade', version)
    results.append({'from': version, 'to': '5.3.8', 'covered_without_uninstall': True,
                    'database_settings_week_dates_agenda_and_file_preserved': True})
    print(json.dumps(results[-1]), flush=True)

rollback = WORK / 'old-key-without-lineage.apk'
sign('LEGACY', candidate, rollback)
rejected = run(ADB + ['install', '--no-incremental', '-r', str(rollback)], check=False)
assert rejected.returncode != 0 and 'INSTALL_FAILED_UPDATE_INCOMPATIBLE' in rejected.stdout + rejected.stderr
test('verifyAfterUpgrade', '5.3.7')
results.append({'old_key_rollback_without_lineage_rejected': True})
(WORK / 'results.json').write_text(json.dumps(results, indent=2), encoding='utf-8')
