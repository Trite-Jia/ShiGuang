"""Build with Python 3.10+, Android SDK (API 37, build-tools 36), Java 17+."""
import pathlib, shutil, os, subprocess, secrets, sys, zipfile, tempfile
P=pathlib.Path
here=P(__file__).resolve().parent
sdk=P(os.environ.get("ANDROID_HOME") or os.environ.get('ANDROID_SDK_ROOT') or P(os.environ['LOCALAPPDATA'])/'Android/Sdk')
bt=sdk/'build-tools/36.0.0'
jar=sdk/'platforms/android-37.0/android.jar'
if not jar.exists():jar=sdk/'platforms/android-36/android.jar'
out=here.parent/'bin'
out.mkdir(exist_ok=True)
def run(*args):
    subprocess.run(list(map(str,args)),check=True)
if len(sys.argv)!=1:raise SystemExit('Usage: python build.py')
lib=here/'lib/scrypt.jar'
import hashlib
assert hashlib.sha256(lib.read_bytes()).hexdigest()=='9a82d218099fb14c10c0e86e7eefeebd8c104de920acdc47b8b4b7a686fb73b4'
os.umask(0o077)
keys=P(os.environ.get('SHIGUANG_SIGNING_DIR') or here.parent/'private-signing')
if 'SHIGUANG_SIGNING_DIR' in os.environ and not all((keys/f).is_file() for f in ['shiguang.p12','password']):
    raise SystemExit('Missing signing files in SHIGUANG_SIGNING_DIR')
keys.mkdir(exist_ok=True)
store=keys/'shiguang.p12'
password=keys/'password'
if not store.exists():
    password.write_text(secrets.token_urlsafe(32))
    run('keytool','-genkeypair','-keystore',store,'-storetype','PKCS12','-storepass:file',password,
        '-alias','album','-keyalg','RSA','-keysize','3072','-validity','10000','-dname','CN=Shiguang Family')
name='Shiguang-Admin-2.1.0.apk'
with tempfile.TemporaryDirectory(dir=out) as tmp:
    t=P(tmp)
    res=t/'res'
    shutil.copytree(here/'res',res)
    manifest=(here/'AndroidManifest.xml').read_text(encoding='utf8')
    (t/'AndroidManifest.xml').write_text(manifest,encoding='utf8')
    run(bt/'aapt2.exe','compile','--dir',res,'-o',t/'compiled.zip')
    run(bt/'aapt2.exe','link','-o',t/'unsigned.apk','--manifest',t/'AndroidManifest.xml','-I',jar,'--java',t/'gen',t/'compiled.zip')
    cls=t/'classes'
    cls.mkdir()
    for f in [*(here/'src').glob('*.java'),*(here.parent/'shared').glob('*.java')]:
        src=f.read_text(encoding='utf8')
        (t/f.name).write_text(src,encoding='utf8')
    run('javac','-encoding','UTF-8','-source','8','-target','8','-bootclasspath',str(jar)+os.pathsep+str(bt/'core-lambda-stubs.jar'),'-classpath',lib,'-d',cls,*t.rglob('*.java'))
    run('jar','cf',t/'app.jar','-C',cls,'.')
    run('java','-cp',bt/'lib/d8.jar','com.android.tools.r8.D8','--min-api','29','--lib',jar,'--output',t,t/'app.jar',lib)
    with zipfile.ZipFile(t/'unsigned.apk','a') as z:
        z.write(t/'classes.dex','classes.dex')
        z.write(here/'lib/LICENSE-2.0.txt','assets/scrypt-LICENSE.txt')
    run(bt/'zipalign.exe','-f','4',t/'unsigned.apk',t/'aligned.apk')
    tool=['java','-jar',bt/'lib/apksigner.jar']
    run(*tool,'sign','--ks',store,'--ks-pass','file:'+str(password),'--out',out/name,t/'aligned.apk')
    run(*tool,'verify','--verbose',out/name)
print(out/name)
