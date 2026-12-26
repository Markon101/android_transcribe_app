"""Exercise the packaged JNI in ART on the S25, using the research watchdog."""
import argparse
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[1]
FORK = Path(os.environ.get("MOSS_REPO", ROOT.parent/'fork')).resolve()
sys.path.insert(0,str(FORK/'scripts'))
from run_asr_pilot import measure, DeviceMonitor


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('backend',choices=['cpu','htp'])
    p.add_argument('model',type=Path)
    p.add_argument('out',type=Path)
    p.add_argument('wavs',nargs='+',type=Path)
    p.add_argument('--timed-segments',action='store_true')
    args = p.parse_args()
    d = args.out.resolve()
    d.mkdir(mode=0o700, parents=True)
    sdk = Path.home()/'android-sdk'
    jar = sdk/'platforms/android-36/android.jar'
    subprocess.run(['javac','--release','11','-d',d,ROOT/'tools/AstraReplay.java'],check=True)
    subprocess.run(['java','-Xmx384m','-cp',sdk/'build-tools/36.0.0/lib/d8.jar',
                    'com.android.tools.r8.D8','--lib',jar,'--min-api','30',
                    '--output',d,d/'AstraReplay.class'],check=True)
    apk = d/'test.apk'
    shutil.copyfile(ROOT/'app/build/outputs/apk/fdroid/debug/app-fdroid-debug.apk',apk)
    for f in [apk,d/'classes.dex']:
        f.chmod(0o400)
    with zipfile.ZipFile(apk) as z:
        (d/'libggml-htp-v79.so').write_bytes(z.read('assets/v79.bin'))
    with apk.open('rb') as f:
        (d/'apk.sha256').write_text(hashlib.file_digest(f,'sha256').hexdigest())
    files = []
    for i,wav in enumerate(args.wavs):
        out = d/f'{i}.pcm'
        subprocess.run(['ffmpeg','-v','error','-nostdin','-i',wav,'-ar','16000',
                        '-ac','1','-f','s16le',out],check=True)
        files.append(str(out))
    env = os.environ.copy()
    for key in ('LD_PRELOAD','ASTRA_DSP_READY','TEST_OFFSET'):
        env.pop(key,None)
    if args.backend=='htp':
        env['ASTRA_DSP_READY']='1'
    if args.timed_segments:
        env['TEST_OFFSET']='1'
    libs = f'{apk}!/lib/arm64-v8a'
    env.update(CLASSPATH=f'{d}/classes.dex:{apk}',ADSP_LIBRARY_PATH=str(d),
               LD_LIBRARY_PATH=libs)
    cmd=['/system/bin/app_process64','-Djava.library.path='+libs,'/system/bin',
         'AstraReplay',str(args.model.resolve()),*files]
    try:
        measure(d,args.backend,cmd,env,2700,DeviceMonitor(battery_ipc=False))
        print((d/(args.backend+'.out')).read_text())
    finally:
        apk.unlink()
        (d/'libggml-htp-v79.so').unlink()
        for f in files:
            Path(f).unlink()


if __name__=='__main__':
    main()
