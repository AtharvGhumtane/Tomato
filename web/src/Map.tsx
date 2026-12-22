import L from 'leaflet';
import 'leaflet/dist/leaflet.css';
import { useEffect, useRef } from 'react';
import type { Point } from './api';

export type Marker = { id: string; kind: 'kitchen' | 'home' | 'rider'; at: Point; label: string };
export type Cell = { id: string; center: Point; surge: boolean; label: string };

const CELL = 0.05;

type Props = {
  label: string;
  markers?: Marker[];
  cells?: Cell[];
  line?: Point[];
  /** Fits the view to the markers again whenever this value changes. */
  fitKey?: string;
  onPick?: (point: Point) => void;
  center?: Point;
};

export function MapView({ label, markers = [], cells = [], line, fitKey = '', onPick, center }: Props) {
  const box = useRef<HTMLDivElement>(null);
  const map = useRef<L.Map>(null);
  const layer = useRef<L.LayerGroup>(null);
  const placed = useRef(new Map<string, L.Marker>());
  const pick = useRef(onPick);
  pick.current = onPick;

  useEffect(() => {
    const m = L.map(box.current!, { zoomControl: false, center: [center?.lat ?? 19.075, center?.lng ?? 72.877], zoom: 14 });
    L.control.zoom({ position: 'bottomright' }).addTo(m);
    L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
      maxZoom: 19,
      attribution: '© <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a>',
    }).addTo(m);
    m.on('click', (e) => pick.current?.({ lat: e.latlng.lat, lng: e.latlng.lng }));
    layer.current = L.layerGroup().addTo(m);
    m.attributionControl.setPrefix(false);
    map.current = m;
    const resize = new ResizeObserver(() => m.invalidateSize());
    resize.observe(box.current!);
    return () => {
      resize.disconnect();
      placed.current.clear();
      m.remove();
    };
    // The map is created once; later changes are applied by the effects below
    // eslint-disable-next-line
  }, []);

  useEffect(() => {
    const seen = new Set(markers.map((m) => m.id));
    for (const [id, marker] of placed.current) {
      if (!seen.has(id)) {
        marker.remove();
        placed.current.delete(id);
      }
    }
    for (const m of markers) {
      const existing = placed.current.get(m.id);
      if (existing) {
        existing.setLatLng(m.at);
        continue;
      }
      const draggable = m.kind === 'home' && !!onPick;
      const marker = L.marker(m.at, {
        draggable,
        keyboard: draggable,
        alt: m.label,
        icon: L.divIcon({ className: `pin pin-${m.kind}`, iconSize: [28, 28], iconAnchor: m.kind === 'home' ? [14, 28] : [14, 14] }),
      });
      marker.bindTooltip(document.createTextNode(m.label) as unknown as HTMLElement, {
        permanent: true,
        direction: 'top',
        offset: [0, m.kind === 'home' ? -30 : -18],
      });
      marker.on('dragend', () => {
        const { lat, lng } = marker.getLatLng();
        pick.current?.({ lat, lng });
      });
      placed.current.set(m.id, marker.addTo(map.current!));
    }
  });

  const drawn = JSON.stringify([cells, line]);
  useEffect(() => {
    layer.current!.clearLayers();
    if (line && line.length > 1) L.polyline(line, { className: 'route', weight: 3, dashArray: '2 8' }).addTo(layer.current!);
    for (const c of cells) {
      const half = CELL / 2;
      L.rectangle(
        [
          [c.center.lat - half, c.center.lng - half],
          [c.center.lat + half, c.center.lng + half],
        ],
        { className: c.surge ? 'cell cell-surge' : 'cell', weight: 1.5 },
      )
        .bindTooltip(document.createTextNode(c.label) as unknown as HTMLElement)
        .addTo(layer.current!);
    }
    // eslint-disable-next-line
  }, [drawn]);

  useEffect(() => {
    const points = [
      ...markers.map((m) => m.at),
      ...cells.flatMap((c) => [
        { lat: c.center.lat - CELL / 2, lng: c.center.lng - CELL / 2 },
        { lat: c.center.lat + CELL / 2, lng: c.center.lng + CELL / 2 },
      ]),
    ];
    if (points.length) map.current!.fitBounds(L.latLngBounds(points), { padding: [60, 60], maxZoom: 16, animate: false });
    // eslint-disable-next-line
  }, [fitKey]);

  return <div ref={box} className="map" role="region" aria-label={label} />;
}
