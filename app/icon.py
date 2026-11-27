import sys
from PIL import Image, ImageDraw
role, color, res = sys.argv[1], sys.argv[2], sys.argv[3]
for d, px in (("mipmap-mdpi",48),("mipmap-xxhdpi",144)):
    S=px*4; im=Image.new("RGBA",(S,S),(0,0,0,0)); dr=ImageDraw.Draw(im)
    dr.rounded_rectangle([0,0,S-1,S-1],radius=S//4,fill=color)
    w=S//16
    if role=="client":  # shopping bag
        dr.rounded_rectangle([S*.24,S*.36,S*.76,S*.8],radius=S//20,fill="white")
        dr.arc([S*.36,S*.18,S*.64,S*.5],180,360,fill="white",width=w)
    else:  # scooter-ish: box on wheels
        dr.rounded_rectangle([S*.22,S*.26,S*.62,S*.6],radius=S//24,fill="white")
        dr.line([S*.62,S*.62,S*.78,S*.62,S*.78,S*.34],fill="white",width=w)
        for cx in (S*.3,S*.72):
            dr.ellipse([cx-S*.08,S*.66,cx+S*.08,S*.82],outline="white",width=w)
    im.resize((px,px),Image.LANCZOS).save(f"{res}/{d}/ic_launcher.png")

# monochrome status-bar icon for notifications
for d, px in (("drawable-mdpi",24),("drawable-xxhdpi",72)):
    S=px*4; im=Image.new("RGBA",(S,S),(0,0,0,0)); dr=ImageDraw.Draw(im); w=S//12
    if role=="client":
        dr.rounded_rectangle([S*.2,S*.34,S*.8,S*.86],radius=S//14,fill="white")
        dr.arc([S*.34,S*.1,S*.66,S*.5],180,360,fill="white",width=w)
    else:
        dr.rounded_rectangle([S*.1,S*.18,S*.6,S*.58],radius=S//18,fill="white")
        dr.line([S*.6,S*.62,S*.82,S*.62,S*.82,S*.3],fill="white",width=w)
        for cx in (S*.24,S*.76):
            dr.ellipse([cx-S*.11,S*.64,cx+S*.11,S*.86],outline="white",width=w)
    im.resize((px,px),Image.LANCZOS).save(f"{res}/{d}/ic_stat.png")
