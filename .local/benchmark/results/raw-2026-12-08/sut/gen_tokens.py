import hmac,hashlib,base64,json,sys
# 사용법: gen_tokens.py <iat> <exp> <out> — loadgen과 같은 iat/exp로 동일 토큰 재생성
sec=b"local-dev-access-secret-min-32-chars!!"
b=lambda d: base64.urlsafe_b64encode(d).rstrip(b"=").decode()
h=b(json.dumps({"alg":"HS256"},separators=(",",":")).encode())
iat,exp,out=int(sys.argv[1]),int(sys.argv[2]),sys.argv[3]
with open(out,"w") as f:
    for i in range(1,20001):
        p=b(json.dumps({"sub":str(i),"role":"THERAPIST","iat":iat,"exp":exp},separators=(",",":")).encode())
        s=b(hmac.new(sec,(h+"."+p).encode(),hashlib.sha256).digest())
        f.write(h+"."+p+"."+s+"\n")
