import re,sys
x=open('u.xml',encoding='utf8').read()
for n in re.findall(r'<node [^>]*>',x):
    q=sys.argv[1].lower(); l=n.lower()
    if f'text="{q}"' in l or f'content-desc="{q}"' in l:
        a=list(map(int,re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',n).groups())); print((a[0]+a[2])//2,(a[1]+a[3])//2); break
