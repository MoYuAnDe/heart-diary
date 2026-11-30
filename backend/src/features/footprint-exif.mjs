import exifr from 'exifr';

// exifr accepts TIFF directly. A WebP stores it in its EXIF RIFF chunk.
function metadataInput(bytes) {
  if (bytes.toString('ascii',0,4)!=='RIFF' || bytes.toString('ascii',8,12)!=='WEBP') return bytes;
  for (let offset=12;offset+8<=bytes.length;) {
    const length=bytes.readUInt32LE(offset+4), start=offset+8, end=start+length;
    if (end>bytes.length) return null;
    if (bytes.toString('ascii',offset,offset+4)==='EXIF') {
      const header=bytes.toString('ascii',start,start+6)==='Exif\0\0'?6:0;
      return bytes.subarray(start+header,end);
    }
    offset=end+(length%2);
  }
  return null;
}

export async function readOriginalExif(bytes, includeTimeWithoutGps=false) {
  try {
    const input=metadataInput(bytes);
    if (!input) return null;
    const tags=await exifr.parse(input,{
      gps:true, exif:['DateTimeOriginal','OffsetTimeOriginal'], ifd0:false,
      reviveValues:false, translateValues:false,
    });
    if (!tags) return null;
    const hasGps=['N','S'].includes(tags.GPSLatitudeRef) && ['W','E'].includes(tags.GPSLongitudeRef) &&
      Number.isFinite(tags.latitude) && Math.abs(tags.latitude)<=90 &&
      Number.isFinite(tags.longitude) && Math.abs(tags.longitude)<=180;
    if (!hasGps && !includeTimeWithoutGps) return null;
    const date=/^([1-9]\d{3}):(\d{2}):(\d{2}) (\d{2}:\d{2}:\d{2})$/.exec(tags.DateTimeOriginal);
    const offset=/^[+-](?:0\d|1[0-4]):[0-5]\d$/.test(tags.OffsetTimeOriginal)?tags.OffsetTimeOriginal:'';
    const clock=date?`${date[1]}-${date[2]}-${date[3]}T${date[4]}${offset}`:null;
    const wallTime=clock?.slice(0,19);
    const parsedTime=Date.parse(wallTime+'Z');
    const takenAt=Number.isFinite(parsedTime) && new Date(parsedTime).toISOString().slice(0,19)===wallTime ? clock : null;
    const reference=tags.GPSAltitudeRef instanceof Uint8Array?tags.GPSAltitudeRef[0]:tags.GPSAltitudeRef;
    const altitude=Number.isFinite(tags.GPSAltitude)&&[0,1].includes(reference)?
      tags.GPSAltitude*(reference===1?-1:1):null;
    const datum=String(tags.GPSMapDatum??'').toUpperCase().replace(/[\s_-]/g,'');
    const coordinateSystem=['','WGS84','WGS1984'].includes(datum)?'WGS84':null;
    return {latitude:hasGps?tags.latitude:null,longitude:hasGps?tags.longitude:null,altitude,takenAt,coordinateSystem};
  } catch {
    // An unsupported or corrupt metadata segment does not invalidate the photo.
    return null;
  }
}
