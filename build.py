src=open('src.html',encoding='utf-8').read()
lib=open('pdf-lib.min.js',encoding='utf-8').read().replace('</script','<\\/script')
pwa='<link rel="manifest" href="manifest.webmanifest">\n<link rel="icon" href="icon-192.png">\n<link rel="apple-touch-icon" href="icon-192.png">'
src=src.replace('/*PDFLIB*/',lib,1)
open('index.html','w',encoding='utf-8').write(src.replace('<!--PWA-->',pwa,1))
