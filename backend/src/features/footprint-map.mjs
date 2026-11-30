import {readFileSync} from 'node:fs';
import {gunzipSync} from 'node:zlib';

const directory = new URL('./footprint-map/', import.meta.url);
const read = name => JSON.parse(readFileSync(new URL(name, directory),'utf8'));
export const cityCatalog = new Map(read('public/cities.json').map(city => [city.code,city]));

let boundaries;
function cityBoundaries() {
  boundaries ??= JSON.parse(gunzipSync(readFileSync(new URL('boundaries.geojson.gz',directory)))).features.map(feature => {
    const {geometry,properties,bbox} = feature;
    return {code:properties.code,bbox,polygons:geometry.type==='Polygon'?[geometry.coordinates]:geometry.coordinates};
  });
  return boundaries;
}

function ringAt(ring,x,y) {
  let inside = false;
  const tolerance = 0.0015;
  for (let i=1;i<ring.length;i++) {
    const [ax,ay]=ring[i-1], [bx,by]=ring[i];
    const dx=bx-ax, dy=by-ay;
    if ((ay>y)!==(by>y) && x<(dx*(y-ay))/dy+ax) inside=!inside;
    if (x<Math.min(ax,bx)-tolerance || x>Math.max(ax,bx)+tolerance ||
        y<Math.min(ay,by)-tolerance || y>Math.max(ay,by)+tolerance) continue;
    const length=dx*dx+dy*dy;
    const t=length?Math.max(0,Math.min(1,((x-ax)*dx+(y-ay)*dy)/length)):0;
    if (Math.hypot(x-ax-t*dx,y-ay-t*dy)<=tolerance) return 'edge';
  }
  return inside?'inside':'outside';
}

export function classifyCity(longitude,latitude) {
  let matched=null;
  for (const {code,bbox:[west,south,east,north],polygons} of cityBoundaries()) {
    if (longitude<west-0.002 || longitude>east+0.002 || latitude<south-0.002 || latitude>north+0.002) continue;
    for (const [shell,...holes] of polygons) {
      const result=ringAt(shell,longitude,latitude);
      if (result==='edge') return null;
      if (result!=='inside') continue;
      const holeStates=holes.map(hole=>ringAt(hole,longitude,latitude));
      if (holeStates.includes('edge')) return null;
      if (holeStates.includes('inside')) continue;
      if (matched && matched!==code) return null;
      matched=code;
    }
  }
  return matched;
}
