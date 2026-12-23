"""Создаёт assets/flux_host.bin: python flux_host_tensors.py ../assets/flux_host.bin

Служебные таблицы FLUX.2 klein 4B для 256x256 и 4 шагов: приращения sigma, эмбеддинги шагов,
среднее и отклонение batch norm из VAE. Из исходных весов читаются только нужные тензоры (HTTP Range).
"""
import json, struct, sys, urllib.request, math
import numpy as np
R="https://huggingface.co/black-forest-labs/FLUX.2-klein-4B/resolve/main/"
def rng(u,a,b):
    q=urllib.request.Request(R+u,headers={"Range":f"bytes={a}-{b-1}"}); return urllib.request.urlopen(q).read()
def tensors(u,want):
    n=struct.unpack("<Q",rng(u,0,8))[0]; h=json.loads(rng(u,8,8+n)); out={}
    for k,v in h.items():
        if k!="__metadata__" and want(k):
            a,b=v["data_offsets"]; raw=rng(u,8+n+a,8+n+b)
            if v["dtype"]=="BF16": x=(np.frombuffer(raw,"<u2").astype("<u4")<<16).view("<f4")
            else: x=np.frombuffer(raw,{"F32":"<f4","F16":"<f2","I64":"<i8"}[v["dtype"]]).astype("<f4")
            out[k]=x.reshape(v["shape"]); print(k,v["dtype"],v["shape"])
    return out
t=tensors("transformer/diffusion_pytorch_model.safetensors",lambda k:"time_guidance_embed" in k)
v=tensors("vae/diffusion_pytorch_model.safetensors",lambda k:k.startswith("bn."))
E2=json.loads(urllib.request.urlopen(R+"vae/config.json").read())["batch_norm_eps"]
S=4; seq=256
a1,b1,a2,b2=8.73809524e-05,1.89833333,0.00016927,0.45666666
m200=a2*seq+b2; m10=a1*seq+b1; a=(m200-m10)/190; mu=a*S+(m200-200*a)
s=np.linspace(1,1/S,S).astype(np.float32); s=(math.exp(mu)/(math.exp(mu)+(1/s-1))).astype(np.float32)
sig=np.append(s,0).astype(np.float32); print("mu",mu,"sigmas",sig)
W=[t[k] for k in sorted(t) if k.endswith("linear_1.weight")][0]; W2=[t[k] for k in t if k.endswith("linear_2.weight")][0]
f=np.exp(-math.log(10000)*np.arange(128,dtype=np.float32)/128); arg=(s*1000)[:,None]*f[None]
p=np.concatenate([np.cos(arg),np.sin(arg)],1).astype(np.float32)   # flip_sin_to_cos
h=p@W.T; h=h/(1+np.exp(-h)); temb=h@W2.T
out=np.concatenate([sig[1:]-sig[:-1],temb.ravel(),v["bn.running_mean"].ravel(),np.sqrt(v["bn.running_var"].ravel()+E2)]).astype("<f4")
print(out.size); out.tofile(sys.argv[1])
