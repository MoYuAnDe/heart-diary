import sys,json,os,warnings,io,struct
from PIL import Image
warnings.simplefilter('error',Image.DecompressionBombWarning)
source,mime,preview,thumb=sys.argv[1:5]
sticker=len(sys.argv)>5 and sys.argv[5]=='sticker'
pixel_limit=32000000 if sticker else 16777216
Image.MAX_IMAGE_PIXELS=pixel_limit

def static_container(data):
    # Reject animation structures even when the file advertises only one frame.
    if data.startswith(b'\x89PNG\r\n\x1a\n'):
        offset=8
        while offset<len(data):
            if offset+12>len(data): raise ValueError('PNG_TRUNCATED')
            size=struct.unpack('>I',data[offset:offset+4])[0]
            kind=data[offset+4:offset+8]
            if offset+12+size>len(data): raise ValueError('PNG_TRUNCATED')
            if kind in (b'acTL',b'fcTL',b'fdAT'): raise ValueError('ANIMATED_IMAGE')
            offset+=12+size
            if kind==b'IEND':
                if offset!=len(data): raise ValueError('PNG_TRAILING_DATA')
                return
        raise ValueError('PNG_NO_END')
    if data[:4]==b'RIFF' and data[8:12]==b'WEBP':
        if len(data)<20 or struct.unpack('<I',data[4:8])[0]+8!=len(data): raise ValueError('WEBP_TRUNCATED')
        offset=12
        while offset<len(data):
            if offset+8>len(data): raise ValueError('WEBP_TRUNCATED')
            kind=data[offset:offset+4]
            size=struct.unpack('<I',data[offset+4:offset+8])[0]
            if offset+8+size>len(data): raise ValueError('WEBP_TRUNCATED')
            if kind in (b'ANIM',b'ANMF') or kind==b'VP8X' and size>0 and data[offset+8]&2: raise ValueError('ANIMATED_IMAGE')
            offset+=8+size+(size&1)
        if offset!=len(data): raise ValueError('WEBP_TRUNCATED')

def encode_sticker(out,budget):
    result=io.BytesIO()
    out.save(result,format='PNG',optimize=True)
    if result.tell()<=budget: return result.getvalue(),'image/png'
    for quality in (86,75,60,40,20):
        result=io.BytesIO()
        out.save(result,format='WEBP',quality=quality,method=6)
        if result.tell()<=budget: return result.getvalue(),'image/webp'
    raise ValueError('VARIANT_BYTES_LIMIT')

with open(source,'rb') as file: data=file.read()
if sticker:
    if not data or len(data)>12582912: raise ValueError('ORIGINAL_BYTES_LIMIT')
    static_container(data)
# Verify the structure, then reopen and decode the complete pixel stream.
with Image.open(io.BytesIO(data)) as checked:
    expected={'JPEG':'image/jpeg','PNG':'image/png','WEBP':'image/webp'}
    if checked.format not in (('JPEG','PNG','WEBP') if sticker else ('JPEG','PNG')) or expected[checked.format]!=mime: raise ValueError('MIME_MISMATCH')
    if checked.width<1 or checked.height<1 or checked.width*checked.height>pixel_limit: raise ValueError('PIXELS_LIMIT')
    if sticker and (getattr(checked,'is_animated',False) or getattr(checked,'n_frames',1)!=1): raise ValueError('ANIMATED_IMAGE')
    checked.verify()
with Image.open(io.BytesIO(data)) as im:
    im.load()
    result={'width':im.width,'height':im.height,'variants':[]}
    for target,size,budget in ((preview,512,524288),(thumb,160,131072)) if sticker else ((preview,1280,None),(thumb,320,None)):
        out=im.convert('RGBA' if sticker and ('A' in im.getbands() or 'transparency' in im.info) else 'RGB')
        out.thumbnail((size,size),Image.Resampling.LANCZOS)
        if sticker:
            encoded,output_mime=encode_sticker(out,budget)
            with open(target,'wb') as file: file.write(encoded);file.flush();os.fsync(file.fileno())
        else:
            output_mime='image/png'
            out.save(target,format='PNG')
            with open(target,'rb') as file: os.fsync(file.fileno())
        result['variants'].append({'width':out.width,'height':out.height,'mime':output_mime})
print(json.dumps(result))
