# Builds index.html (one self-contained file) from src.html and the bundled libraries.
import os
here=os.path.dirname(os.path.abspath(__file__))
rd=lambda n:open(os.path.join(here,n),encoding='utf-8').read()
safe=lambda s:s.replace('</script','<\\/script')
src=rd('src.html')
src=src.replace('/*PDFLIB*/',safe(rd('pdf-lib.min.js')),1)
import base64
fonts=os.path.join(here,'fonts')
for k,n in (('FONT_HE','heebo-hebrew-wght-normal.woff2'),('FONT_LA','heebo-latin-wght-normal.woff2')):
    src=src.replace('/*%s*/'%k,base64.b64encode(open(os.path.join(fonts,n),'rb').read()).decode(),1)
import json,glob
ed={os.path.basename(p)[5:-4]:base64.b64encode(open(p,'rb').read()).decode() for p in sorted(glob.glob(os.path.join(fonts,'edit-*.ttf')))}
src=src.replace('/*EDITFONTS*/',json.dumps(ed),1)
src=src.replace('/*PDFJS*/',safe(rd('pdfjs.min.js')),1)
src=src.replace('/*PDFJSW*/',safe(rd('pdfjs.worker.min.js')),1)
pwa='<link rel="manifest" href="manifest.webmanifest">\n<link rel="icon" href="icon-192.png">\n<link rel="apple-touch-icon" href="icon-192.png">'
src=src.replace('<!--PWA-->',pwa,1)
open(os.path.join(here,'index.html'),'w',encoding='utf-8').write(src)
a=os.path.join(here,'android/app/src/main/assets')
if os.path.isdir(a):open(os.path.join(a,'index.html'),'w',encoding='utf-8').write(src)
print('built',len(src)//1024,'KB')
