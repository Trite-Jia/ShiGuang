"""One-time local handoff. The USB operator supplies the receiver public key."""
from pathlib import Path
import sys,os,json,time,ssl,hashlib,signal,socket,base64,struct,traceback,shutil,http.client,secrets
from cryptography import x509
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives import serialization as ser,hashes

os.umask(0o077)
pub='@PUBLIC@'
b=Path.home()/'.a97'
sys.path.insert(0,str(b))
import SGAdmin as a
boot=Path.home()/'.termux/boot'
backup=b/'before-native'
scripts=['79-sg-admin','80-a97-album']
note=Path('/sdcard/Download/@RESULT@').open('x')
def log(*s):print(*s,file=note,flush=True)
def b64(v):return base64.b64encode(v).decode()
def read(f,default=None):return a.read(f,default)
def processes():
 for p in Path('/proc').iterdir():
    try:
        if not p.name.isdigit():continue
        args=(p/'cmdline').read_bytes().split(b'\0')
        if str(b/'SGAdmin.py').encode() in args and b'serve' in args:yield int(p.name)
    except (OSError,ValueError):pass
def state():
 s=read('settings.json')
 users={}
 ah=a.hasher()
 rows={x[0]:x for x in read('passwords.json',[])}
 locked=read('control-locked.json',{})
 for u,pw in s['users'].items():
    assert u.isascii() and u.isidentifier()
    default=ah.hash(u+':'+pw)
    row=rows.get(u)
    blocked=bool(u in locked and locked[u]['blocked']==row)
    if blocked:row=locked[u]['previous']
    if row:assert row[1]==default
    users[u]=dict(legacy=row[2] if row else default,blocked=blocked,changed=bool(row))
 pem=(b/'server.pem').read_bytes()
 cfg=dict(users=users,salt=ah.salt.decode(),video=a.prefs(),live=a.running(),
     cert=b64(x509.load_pem_x509_certificate(pem).public_bytes(ser.Encoding.DER)),
     pk=b64(ser.load_pem_private_key(pem,None).private_bytes(ser.Encoding.DER,ser.PrivateFormat.PKCS8,ser.NoEncryption())))
 if (b/'control-auth.json').is_file():cfg['admin']=read('control-auth.json')
 return cfg
def cached(root,cfg):
 for u in cfg['users']:
    if u=='manager':continue
    for p in (root/u).rglob('*'):
        if not p.is_file() or p.is_symlink():continue
        st=p.stat()
        orig=hashlib.sha256(f'{p}:{st.st_mtime_ns}:{st.st_size}:v1'.encode()).hexdigest()
        new=hashlib.sha256(f'/{p.relative_to(root).as_posix()}:{st.st_size}:{st.st_mtime_ns//1000000000}'.encode()).hexdigest()
        for suffix in ['.jpg','-hd.mp4','.mp4']:
            src=((b/'thumbs15'/orig[:2]) if suffix=='.jpg' else b/'previews')/(orig+suffix)
            if src.is_file():yield src,(new+suffix).encode()
def native():
 try:
    c=http.client.HTTPSConnection(a.host(),3924,context=ssl.create_default_context(cafile=str(b/'A97.crt')),timeout=3)
    c.request('GET','/health')
    x=json.loads(c.getresponse().read());c.close()
    return x.get('native') and a.connected() and a.online(3923)
 except Exception:return False
def receive(s,n):
 out=b''
 while len(out)<n:
    b1=s.recv(n-len(out))
    if not b1:raise EOFError()
    out+=b1
 return out
def transfer(s):
 nonce=secrets.token_bytes(32);s.sendall(nonce)
 n=struct.unpack('>H',receive(s,2))[0]
 assert n<=128
 ser.load_der_public_key(base64.b64decode(pub)).verify(receive(s,n),b'SGHost-v2'+nonce,ec.ECDSA(hashes.SHA256()))
 log('receiver verified')
 cfg=state()
 root=Path(read('settings.json')['data'])
 assert root.samefile('/sdcard/Documents/A97Albums')
 assert 'manager' in cfg['users'] and cfg['live']
 data=json.dumps(cfg).encode()
 s.sendall(struct.pack('>I',len(data))+data)
 log('state sent',len(cfg['users']),'accounts',int('admin' in cfg))
 count=0;size=0
 for src,name in cached(root,cfg):
    try:f=src.open('rb')
    except FileNotFoundError:continue
    with f:
        length=os.fstat(f.fileno()).st_size
        if not length:continue
        s.sendall(struct.pack('>H',len(name))+name+struct.pack('>Q',length))
        while chunk:=f.read(524288):s.sendall(chunk)
        count+=1;size+=length
        if count%100==0:log('cache',count,size>>20)
 s.sendall(b'\0\0')
 log('transfer complete',count,size>>20)
 assert receive(s,1)==b'R' and state()==cfg
 pids=list(processes())
 assert len(pids)==1 and all((boot/n).is_file() and not (backup/n).exists() for n in scripts)
 backup.mkdir(exist_ok=True)
 try:
    for n in scripts:(boot/n).rename(backup/n)
    assert pids==list(processes())
    os.kill(pids[0],signal.SIGTERM)
    assert a.waitfor(lambda:not a.connected(),10)
    a.stop()
    assert a.waitfor(a.stopped,14)
    cfg['live']=False
    assert state()==cfg
    log('ports released')
    s.sendall(b'G')
    assert receive(s,1)==b'L'
    log('native handoff acknowledged')
 except Exception:
    if not native():
        for n in scripts:
            if (backup/n).is_file() and not (boot/n).exists():(backup/n).rename(boot/n)
        if not a.connected():a.spawn('-I',b/'SGAdmin.py','serve')
        if not a.running():a.spawn(b/'nas.py','start')
        log('rollback requested')
    raise
 log('native healthy',a.waitfor(native,15))
def main():
 ctx=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER);ctx.load_cert_chain(b/'server.pem')
 log('starting',len(list(processes())),a.running())
 with socket.socket() as srv:
    srv.setsockopt(socket.SOL_SOCKET,socket.SO_REUSEADDR,1)
    srv.bind(('127.0.0.1',3936));srv.listen(1);srv.settimeout(50)
    sock,_=srv.accept()
    with sock:
        sock.settimeout(110)
        with ctx.wrap_socket(sock,server_side=True) as s:transfer(s)
try:main()
except Exception as e:log('error',type(e).__name__,[i.lineno for i in traceback.extract_tb(e.__traceback__)])
