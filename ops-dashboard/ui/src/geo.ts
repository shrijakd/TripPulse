import type { Place } from './types';

/**
 * Equirectangular projection of the demo region (Western and Southern Europe) onto the map's
 * viewBox. A schematic, not a map: good enough to see where things are happening.
 */
export const VIEW = { width: 760, height: 560 };
const BOUNDS = { west: -12, east: 26, south: 35, north: 56 };
// Longitudes shrink with latitude; scale x by cos(mid-latitude) so shapes are not stretched.
const MID_LAT = ((BOUNDS.north + BOUNDS.south) / 2) * (Math.PI / 180);

export function project(place: Pick<Place, 'lat' | 'lon'>): { x: number; y: number } {
  const spanX = (BOUNDS.east - BOUNDS.west) * Math.cos(MID_LAT);
  const spanY = BOUNDS.north - BOUNDS.south;
  const scale = Math.min(VIEW.width / spanX, VIEW.height / spanY);
  const offsetX = (VIEW.width - spanX * scale) / 2;
  const offsetY = (VIEW.height - spanY * scale) / 2;
  return {
    x: round(offsetX + (place.lon - BOUNDS.west) * Math.cos(MID_LAT) * scale),
    y: round(offsetY + (BOUNDS.north - place.lat) * scale),
  };
}

function round(n: number): number {
  return Math.round(n * 10) / 10;
}

/** Every demo airport, so the map has a frame even before anything happens. */
export const AIRPORTS: Place[] = [
  { code: 'LHR', name: 'London Heathrow', lat: 51.47, lon: -0.4543 },
  { code: 'LGW', name: 'London Gatwick', lat: 51.1537, lon: -0.1821 },
  { code: 'CDG', name: 'Paris Charles de Gaulle', lat: 49.0097, lon: 2.5479 },
  { code: 'ORY', name: 'Paris Orly', lat: 48.7262, lon: 2.3652 },
  { code: 'FRA', name: 'Frankfurt', lat: 50.0379, lon: 8.5622 },
  { code: 'MUC', name: 'Munich', lat: 48.3537, lon: 11.775 },
  { code: 'AMS', name: 'Amsterdam Schiphol', lat: 52.3105, lon: 4.7683 },
  { code: 'MAD', name: 'Madrid Barajas', lat: 40.4983, lon: -3.5676 },
  { code: 'BCN', name: 'Barcelona El Prat', lat: 41.2974, lon: 2.0833 },
  { code: 'LIS', name: 'Lisbon', lat: 38.7742, lon: -9.1342 },
  { code: 'FCO', name: 'Rome Fiumicino', lat: 41.8003, lon: 12.2389 },
  { code: 'MXP', name: 'Milan Malpensa', lat: 45.6301, lon: 8.7255 },
  { code: 'ATH', name: 'Athens', lat: 37.9364, lon: 23.9445 },
  { code: 'ZRH', name: 'Zurich', lat: 47.4582, lon: 8.5555 },
  { code: 'VIE', name: 'Vienna', lat: 48.1103, lon: 16.5697 },
  { code: 'DUB', name: 'Dublin', lat: 53.4264, lon: -6.2499 },
];

/** Marker radius grows with the number of affected bookings, gently. */
export function radiusFor(affected: number): number {
  return Math.min(26, 7 + Math.sqrt(Math.max(0, affected)) * 1.6);
}
