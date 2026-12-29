# A stand-in Android TV: python faketv.py [--reject]. Uses androidtvremote2's own message definitions.
import socket,threading,hashlib,sys,secrets,time
from OpenSSL import SSL,crypto
from cryptography import x509
from cryptography.x509.oid import NameOID
from cryptography.hazmat.primitives import hashes,serialization
from cryptography.hazmat.primitives.asymmetric import rsa
import datetime
from androidtvremote2.polo_pb2 import OuterMessage,Options
from androidtvremote2.remotemessage_pb2 import RemoteMessage
from google.protobuf.internal.encoder import _EncodeVarint
k=rsa.generate_private_key(65537,2048); n=x509.Name([x509.NameAttribute(NameOID.COMMON_NAME,'faketv')])
c=x509.CertificateBuilder().subject_name(n).issuer_name(n).public_key(k.public_key()).serial_number(5).not_valid_before(datetime.datetime(2020,1,1)).not_valid_after(datetime.datetime(2040,1,1)).sign(k,hashes.SHA256())
ctx=SSL.Context(SSL.TLS_SERVER_METHOD); ctx.use_privatekey(crypto.PKey.from_cryptography_key(k)); ctx.use_certificate(crypto.X509.from_cryptography(c))
ctx.set_verify(SSL.VERIFY_PEER|SSL.VERIFY_FAIL_IF_NO_PEER_CERT,lambda *a:True)
ctx.set_session_id(b'x')
paired=set()
def log(*a): print(*a,flush=True)
def rx(s):
    sz=sh=0
    while True:
        b=s.recv(1)[0]; sz|=(b&127)<<sh; sh+=7
        if not b&128: break
    d=b''
    while len(d)<sz: d+=s.recv(sz-len(d))
    return d
def tx(s,m):
    b=m.SerializeToString(); o=[]; _EncodeVarint(o.append,len(b)); s.sendall(b''.join(o)+b)
def ib(v): return v.to_bytes((v.bit_length()+7)//8,'big')
def pair(s):
    peer=s.get_peer_certificate().to_cryptography(); peer.verify_directly_issued_by(peer)
    def m():
        x=OuterMessage(); x.protocol_version=2; x.status=200; return x
    r=OuterMessage.FromString(rx(s)); assert r.pairing_request.service_name=='atvremote'; log('PAIRING FROM',r.pairing_request.client_name)
    a=m(); a.pairing_request_ack.server_name='Fake TV'; tx(s,a)
    r=OuterMessage.FromString(rx(s)); assert r.options.input_encodings[0].symbol_length==6 and r.options.input_encodings[0].type==3 and r.options.preferred_role==1
    a=m(); a.options.CopyFrom(r.options); tx(s,a)
    r=OuterMessage.FromString(rx(s)); assert r.configuration.client_role==1 and r.configuration.encoding.type==3
    a=m(); a.configuration_ack.SetInParent(); tx(s,a)
    nonce=secrets.token_bytes(2); p=peer.public_key().public_numbers(); q=k.public_key().public_numbers()
    h=hashlib.sha256(ib(p.n)+ib(p.e)+ib(q.n)+ib(q.e)+nonce).digest()
    code=(h[:1]+nonce).hex().upper(); log('CODE',code)
    r=OuterMessage.FromString(rx(s)); a=m()
    if r.secret.secret!=h: a.status=402; tx(s,a); log('BAD SECRET'); return
    a.secret_ack.secret=h; tx(s,a); paired.add(p.n); log('PAIRED')
def remote(s):
    p=s.get_peer_certificate().to_cryptography().public_key().public_numbers().n
    if p not in paired: log('UNPAIRED CLIENT'); return
    m=RemoteMessage(); m.remote_configure.code1=0x26f; m.remote_configure.device_info.model='Fake'; tx(s,m)
    r=RemoteMessage.FromString(rx(s)); log('CONFIG',r.remote_configure.code1,r.remote_configure.device_info.package_name)
    m=RemoteMessage(); m.remote_set_active.SetInParent(); tx(s,m)
    r=RemoteMessage.FromString(rx(s)); log('ACTIVE',r.remote_set_active.active)
    m=RemoteMessage(); m.remote_ping_request.val1=300; tx(s,m)
    r=RemoteMessage.FromString(rx(s)); assert r.remote_ping_response.val1==300
    m=RemoteMessage(); m.remote_set_volume_level.volume_level=5; tx(s,m)
    m=RemoteMessage(); m.remote_start.started=True; tx(s,m)
    r=RemoteMessage.FromString(rx(s)); log('COMMAND',str(r).replace('\n',' '))
    m=RemoteMessage(); m.remote_ime_key_inject.app_info.app_package='com.example.livetv'; m.remote_ime_key_inject.app_info.counter=3; tx(s,m)
    time.sleep(.5)
def serve(port,f):
    l=socket.socket(); l.setsockopt(socket.SOL_SOCKET,socket.SO_REUSEADDR,1); l.bind(('0.0.0.0',port)); l.listen(5)
    while True:
        c,_=l.accept()
        def h(c=c):
            s=SSL.Connection(ctx,c); s.set_accept_state()
            try: s.do_handshake(); log('TLS',s.get_protocol_version_name()); f(s)
            except Exception as e: log('END',port,type(e).__name__,e)
            finally:
                try: s.shutdown()
                except Exception: pass
                c.close()
        threading.Thread(target=h,daemon=True).start()
threading.Thread(target=serve,args=(6467,pair),daemon=True).start(); serve(6466,remote)
