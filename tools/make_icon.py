"""Draws the icon of a game: make_icon.py <game folder> <digit>. Colors are from android/game.json."""
import json, math, sys
from pathlib import Path
from PIL import Image,ImageDraw,ImageFilter,ImageFont
N=1728; U=N/108
A=Path(sys.argv[1])/'android'; GAME=json.loads((A/'game.json').read_text())
ABYSS,HULL,GLOW,STEEL,SIGNAL,MIST,FOAM=(tuple(int(c[i:i+2],16) for i in (0,2,4)) for c in GAME['colors'])
def lerp(a,b,t): return tuple(round(x+(y-x)*t) for x,y in zip(a,b))
small=Image.new('RGB',(108,108))
for y in range(108):
    for x in range(108): small.putpixel((x,y),lerp(tuple(min(255,round(c*1.5)) for c in STEEL),ABYSS,min(1,(x+y)/216)))
bg=small.resize((N,N),Image.BICUBIC).convert('RGBA')
gx,gy,R=77*U,31*U,70*U
layer=Image.new('RGBA',(N,N)); d=ImageDraw.Draw(layer)
if GAME.get('background')=='terrain':
    hills=((24,20,30,1),(88,34,26,.9),(56,86,34,1),(4,92,24,.8),(108,98,30,.9))
    def ground(x,y): return sum(h*math.exp(-((x-a)**2+(y-b)**2)/q/q) for a,b,q,h in hills)+.05*(math.sin(x/9+y/14)+math.sin(y/8-x/12))
    G=[[ground(x*.75,y*.75) for x in range(146)] for y in range(146)]; c=.75*U
    for level in range(1,10):
        t=level*.12
        for y in range(145):
            for x in range(145):
                for tri in (((x,y),(x+1,y),(x,y+1)),((x+1,y+1),(x+1,y),(x,y+1))):
                    p=[]
                    for (ax,ay),(bx,by) in ((tri[0],tri[1]),(tri[1],tri[2]),(tri[2],tri[0])):
                        m,n=G[ay][ax],G[by][bx]
                        if (m<t)!=(n<t): k=(t-m)/(n-m); p.append(((ax+(bx-ax)*k)*c,(ay+(by-ay)*k)*c))
                    if len(p)==2: d.line(p,fill=(*SIGNAL,210 if level%3==0 else 120),width=int((1.3 if level%3==0 else .8)*U))
    bg=Image.alpha_composite(bg,layer)
else:
    cone=Image.new('RGBA',(N,N)); c=ImageDraw.Draw(cone)
    for k in range(80,0,-1):
        r=R*k/80; c.pieslice([gx-r,gy-r,gx+r,gy+r],117,161,fill=(*SIGNAL,int(235*(1-k/80)**0.8+14)))
    for line in ([(0,33),(30,33),(30,22),(52,22),(52,0)],[(0,80),(26,80),(26,108)],[(108,70),(83,70),(83,84),(68,84),(68,108)]):
        d.line([(x*U,y*U) for x,y in line],fill=(*SIGNAL,130),width=int(1.2*U),joint='curve')
    bg=Image.alpha_composite(Image.alpha_composite(bg,cone),layer)
    r=3*U; ImageDraw.Draw(bg).ellipse([gx-r,gy-r,gx+r,gy+r],fill=(*FOAM,255))
font=ImageFont.truetype('/usr/share/fonts/truetype/google-fonts/ofl/roboto/Roboto[wdth,wght].ttf',int((62 if len(sys.argv[2])==1 else 40)*U)); font.set_variation_by_axes([900,75])
fg=Image.new('RGBA',(N,N)); f=ImageDraw.Draw(fg); b=f.textbbox((0,0),sys.argv[2],font=font); x=(N-(b[2]-b[0]))/2-b[0]-3*U; y=(N-(b[3]-b[1]))/2-b[1]+1*U
sh=Image.new('RGBA',(N,N)); ImageDraw.Draw(sh).text((x+0.8*U,y+1.4*U),sys.argv[2],font=font,fill=(*ABYSS,220)); fg=Image.alpha_composite(fg,sh.filter(ImageFilter.GaussianBlur(1.6*U)))
ImageDraw.Draw(fg).text((x,y),sys.argv[2],font=font,fill=(*FOAM,255))

for n in ('drawable-nodpi','mipmap-mdpi','mipmap-hdpi','mipmap-xhdpi','mipmap-xxhdpi','mipmap-xxxhdpi'): (A/'res'/n).mkdir(parents=True,exist_ok=True)
full=Image.alpha_composite(bg,fg).crop((int(18*U),int(18*U),int(90*U),int(90*U)))
m=Image.new('L',full.size,0); ImageDraw.Draw(m).ellipse([0,0,full.width-1,full.height-1],fill=255); full.putalpha(m)
for n,q in (('m',48),('h',72),('xh',96),('xxh',144),('xxxh',192)): full.resize((q,q),Image.LANCZOS).save(A/f'res/mipmap-{n}dpi/icon.png')
o=Image.new('RGB',(620,260),(40,40,44))
for q,p in ((220,(20,20)),(72,(280,94)),(48,(380,106))):
    t=full.resize((q,q),Image.LANCZOS); o.paste(t,p,t)
o.save('/tmp/icon.png')
bg.convert('RGB').resize((432,432),Image.LANCZOS).save(A/'res/drawable-nodpi/icon_background.png'); fg.resize((432,432),Image.LANCZOS).save(A/'res/drawable-nodpi/icon_foreground.png')
