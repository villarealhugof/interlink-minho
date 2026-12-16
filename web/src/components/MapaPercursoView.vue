<script setup>
import { ref, watch, onMounted, onUnmounted, nextTick } from 'vue';
import L from 'leaflet';
import 'leaflet/dist/leaflet.css';
import { MapPin, LocateFixed, TriangleAlert, Footprints } from 'lucide-vue-next';
import { api } from '../api.js';

const props = defineProps({
  analysisId: { type: String, required: true },
  alternativaId: { type: String, required: true },
  alternativas: { type: Array, default: () => [] }
});

const emit = defineEmits(['selecionar-alternativa']);

const mapEl = ref(null);
const carregando = ref(false);
const erro = ref('');
const geometria = ref(null);

let map = null;
let camadaPercurso = null;
let ultimaBounds = null;
let sequenciaPedido = 0;

const CORES_SEGMENTOS = ['#0f5ea8', '#0d7a6d', '#6b46c1', '#b45309'];

function escaparHtml(texto) {
  return String(texto ?? '')
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;');
}

function criarMarcadorEtiqueta(texto, classe) {
  return L.divIcon({
    className: 'map-pin-wrapper',
    html: `<span class="map-pin ${classe}">${escaparHtml(texto)}</span>`,
    iconSize: [28, 28],
    iconAnchor: [14, 14]
  });
}

function inicializarMapa() {
  if (!mapEl.value || map) return;
  map = L.map(mapEl.value, {
    center: [41.5518, -8.4229],
    zoom: 13,
    scrollWheelZoom: true
  });
  L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png', {
    maxZoom: 19,
    attribution: '&copy; <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener">OpenStreetMap</a>'
  }).addTo(map);
  camadaPercurso = L.layerGroup().addTo(map);
}

function recentrar() {
  if (!map || !ultimaBounds) return;
  map.fitBounds(ultimaBounds, { padding: [36, 36], maxZoom: 16 });
}

function desenharGeometria(dados) {
  if (!map || !camadaPercurso) return;
  camadaPercurso.clearLayers();
  ultimaBounds = null;
  if (!dados) return;

  const todosPontos = [];

  // 1. Traçados de autocarro (shapes.txt ou fallback por paragens)
  for (const seg of dados.segmentos || []) {
    const cor = CORES_SEGMENTOS[seg.indice % CORES_SEGMENTOS.length];
    const pts = (seg.pontos || []).filter(p => Array.isArray(p) && p.length === 2);
    if (pts.length >= 2) {
      const linha = L.polyline(pts, {
        color: cor,
        weight: 5,
        opacity: 0.9,
        dashArray: seg.aproximada ? '8, 6' : null
      });
      const nomeLinha = seg.linhaNomeCurto ? `Linha ${seg.linhaNomeCurto}` : seg.tripId;
      linha.bindPopup(
        `<strong>${escaparHtml(nomeLinha)}</strong>` +
        (seg.linhaNomeLongo ? `<br>${escaparHtml(seg.linhaNomeLongo)}` : '') +
        `<br>Viagem: <code>${escaparHtml(seg.tripId)}</code>` +
        `<br>${escaparHtml(seg.horaPartida)} → ${escaparHtml(seg.horaChegada)}` +
        `<br><small>${seg.aproximada ? 'Traçado aproximado por paragens' : `Geometria oficial GTFS (shape ${escaparHtml(seg.shapeId)})`}</small>`
      );
      linha.addTo(camadaPercurso);
      for (const p of pts) todosPontos.push(p);
    }

    // 2. Paragens do segmento (origem, intermédias, transbordo, destino)
    for (const p of seg.paragens || []) {
      if (p.lat == null || p.lon == null) continue;
      const coord = [p.lat, p.lon];
      todosPontos.push(coord);
      const nomeLinha = seg.linhaNomeCurto ? `Linha ${seg.linhaNomeCurto}` : seg.tripId;
      const popup = `<strong>${escaparHtml(p.nome)}</strong> (paragem ${escaparHtml(p.stopId)})` +
        `<br>${escaparHtml(nomeLinha)} · ${escaparHtml(p.horaPartida || p.horaChegada)}` +
        `<br><small>${escaparHtml(
          p.papel === 'ORIGEM' ? 'Origem da viagem' :
          p.papel === 'DESTINO' ? 'Destino da viagem' :
          p.papel === 'TRANSBORDO' ? 'Paragem de transbordo' : 'Paragem intermédia'
        )}</small>`;

      if (p.papel === 'ORIGEM') {
        L.marker(coord, { icon: criarMarcadorEtiqueta('O', 'pin-origem'), zIndexOffset: 500 })
          .bindPopup(popup)
          .addTo(camadaPercurso);
      } else if (p.papel === 'DESTINO') {
        L.marker(coord, { icon: criarMarcadorEtiqueta('D', 'pin-destino'), zIndexOffset: 500 })
          .bindPopup(popup)
          .addTo(camadaPercurso);
      } else if (p.papel === 'INTERMEDIA') {
        L.circleMarker(coord, {
          radius: 4.5,
          color: cor,
          weight: 2,
          fillColor: '#ffffff',
          fillOpacity: 1
        }).bindPopup(popup).addTo(camadaPercurso);
      }
    }
  }

  // 3. Transbordos, percursos pedonais diferenciados e ligações inviáveis
  for (const tr of dados.transbordos || []) {
    const inviavel = Boolean(tr.inviavel);
    const pedonal = Boolean(tr.pedonal);

    if (pedonal && Array.isArray(tr.pontosPedonais) && tr.pontosPedonais.length >= 2) {
      const linhaPed = L.polyline(tr.pontosPedonais, {
        color: inviavel ? '#c62828' : '#d97706',
        weight: 4,
        opacity: 0.95,
        dashArray: '6, 8'
      });
      const distTxt = tr.distanciaMetros != null ? `${Math.round(tr.distanciaMetros)} m · ` : '';
      const tempoTxt = tr.tempoPedonalSeg != null ? `${tr.tempoPedonalSeg} s a pé` : '';
      linhaPed.bindPopup(
        `<strong>Percurso pedonal (${escaparHtml(tr.transbordoId)})</strong>` +
        `<br>${escaparHtml(tr.paragemChegadaNome)} → ${escaparHtml(tr.paragemPartidaNome)}` +
        `<br>${escaparHtml(distTxt + tempoTxt)}` +
        `<br><small>${escaparHtml(tr.notaGeometria || 'Percurso pedonal aproximado.')}</small>`
      );
      linhaPed.addTo(camadaPercurso);
      for (const p of tr.pontosPedonais) todosPontos.push(p);
    }

    if (tr.latChegada != null && tr.lonChegada != null) {
      const coord = [tr.latChegada, tr.lonChegada];
      todosPontos.push(coord);
      const classe = inviavel ? 'pin-inviavel' : tr.esperaProlongada ? 'pin-aviso' : 'pin-transbordo';
      const simbolo = inviavel ? '!' : 'T';
      const popupTr =
        `<strong>${inviavel ? 'Ligação inviável' : 'Transbordo'} · ${escaparHtml(tr.transbordoId)}</strong>` +
        `<br>${escaparHtml(tr.paragemChegadaNome)}` +
        (pedonal ? ` → ${escaparHtml(tr.paragemPartidaNome)} (a pé)` : ' (mesma paragem)') +
        `<br>${escaparHtml(tr.horaChegada)} → ${escaparHtml(tr.horaPartida)}` +
        (tr.tempoDisponivelSeg != null ? `<br>Disponível: ${tr.tempoDisponivelSeg} s · Mínimo: ${tr.tempoMinimoSeg ?? '—'} s` : '') +
        (tr.justificacao ? `<br><small>${escaparHtml(tr.justificacao)}</small>` : '');

      L.marker(coord, { icon: criarMarcadorEtiqueta(simbolo, classe), zIndexOffset: inviavel ? 700 : 400 })
        .bindPopup(popupTr)
        .addTo(camadaPercurso);
    }

    if (pedonal && tr.latPartida != null && tr.lonPartida != null) {
      L.circleMarker([tr.latPartida, tr.lonPartida], {
        radius: 6,
        color: inviavel ? '#c62828' : '#d97706',
        weight: 2.5,
        fillColor: '#fff7ed',
        fillOpacity: 1
      })
        .bindPopup(`<strong>Embarque após marcha</strong><br>${escaparHtml(tr.paragemPartidaNome)} (${escaparHtml(tr.horaPartida)})`)
        .addTo(camadaPercurso);
    }
  }

  if (todosPontos.length > 0) {
    ultimaBounds = L.latLngBounds(todosPontos);
    map.fitBounds(ultimaBounds, { padding: [36, 36], maxZoom: 16 });
  }
}

async function carregarMapa() {
  if (!props.analysisId || !props.alternativaId) return;
  const atual = ++sequenciaPedido;
  carregando.value = true;
  erro.value = '';
  try {
    const resp = await api.obterMapaAnalise(props.analysisId, props.alternativaId);
    if (atual !== sequenciaPedido) return;
    geometria.value = resp;
    await nextTick();
    inicializarMapa();
    if (map) {
      map.invalidateSize();
      desenharGeometria(resp);
    }
  } catch (e) {
    if (atual === sequenciaPedido) {
      erro.value = e.message || 'Não foi possível carregar a geometria do percurso.';
      geometria.value = null;
    }
  } finally {
    if (atual === sequenciaPedido) carregando.value = false;
  }
}

onMounted(async () => {
  await nextTick();
  inicializarMapa();
  await carregarMapa();
});

onUnmounted(() => {
  if (map) {
    map.remove();
    map = null;
    camadaPercurso = null;
  }
});

watch(
  () => [props.analysisId, props.alternativaId],
  () => carregarMapa()
);
</script>

<template>
  <section class="panel map-panel" aria-labelledby="titulo-mapa-percurso">
    <div class="map-header">
      <div>
        <h3 id="titulo-mapa-percurso" class="map-title">
          <MapPin :size="17" :stroke-width="1.9" aria-hidden="true" />
          <span>Mapa interativo do percurso</span>
        </h3>
        <p class="section-sub mt-0">
          OpenStreetMap + traçados GTFS (<code>shapes.txt</code>), paragens intermédias, transbordos e percursos pedonais.
        </p>
      </div>
      <div class="inline-wrap">
        <select
          v-if="alternativas.length > 1"
          class="field-select field-select-sm"
          aria-label="Selecionar alternativa no mapa"
          :value="alternativaId"
          @change="emit('selecionar-alternativa', $event.target.value)"
        >
          <option v-for="a in alternativas" :key="a.alternativaId" :value="a.alternativaId">
            {{ a.alternativaId }} · {{ a.segmentos?.[0]?.horaPartida }} – {{ a.segmentos?.[a.segmentos.length - 1]?.horaChegada }}
          </option>
        </select>
        <button type="button" class="btn btn-secondary btn-sm" :disabled="!geometria" @click="recentrar">
          <LocateFixed :size="15" :stroke-width="1.8" aria-hidden="true" />
          <span>Centrar</span>
        </button>
      </div>
    </div>

    <div v-if="erro" class="notice notice-danger" role="alert">
      <div class="notice-body">
        <TriangleAlert :size="17" :stroke-width="1.8" aria-hidden="true" />
        <span>{{ erro }}</span>
      </div>
    </div>

    <div v-if="geometria?.resumo?.temPercursoPedonalAproximado" class="notice notice-warning map-notice" role="status">
      <div class="notice-body">
        <Footprints :size="17" :stroke-width="1.8" aria-hidden="true" />
        <span>
          <strong>Percurso pedonal aproximado:</strong> não existe geometria de arruamento disponível em
          <code>geografia_pedonal.json</code>; a ligação a pé é representada em linha tracejada entre paragens
          (distância e tempo calculados via OSRM).
        </span>
      </div>
    </div>

    <div v-if="geometria?.resumo?.totalInviaveis > 0" class="notice notice-danger map-notice" role="status">
      <div class="notice-body">
        <TriangleAlert :size="17" :stroke-width="1.8" aria-hidden="true" />
        <span>
          Esta alternativa inclui <strong>{{ geometria.resumo.totalInviaveis }} ligação(ões) inviável(eis)</strong>,
          assinaladas a vermelho (<strong>!</strong>) no mapa.
        </span>
      </div>
    </div>

    <div class="map-canvas-wrap">
      <div ref="mapEl" class="map-canvas" role="region" aria-label="Mapa interativo do percurso"></div>
      <div v-if="carregando" class="map-loading">A carregar geometria do percurso…</div>
    </div>

    <div class="map-legend" aria-label="Legenda do mapa">
      <span class="legend-item"><span class="legend-line bus-1"></span>Autocarro (1.º segmento)</span>
      <span class="legend-item"><span class="legend-line bus-2"></span>Autocarro (2.º segmento)</span>
      <span class="legend-item"><span class="legend-line walk"></span>Percurso pedonal (aprox.)</span>
      <span class="legend-item"><span class="legend-dot dot-origem">O</span>Origem</span>
      <span class="legend-item"><span class="legend-dot dot-destino">D</span>Destino</span>
      <span class="legend-item"><span class="legend-dot dot-intermedia"></span>Paragem intermédia</span>
      <span class="legend-item"><span class="legend-dot dot-transbordo">T</span>Transbordo viável</span>
      <span class="legend-item"><span class="legend-dot dot-inviavel">!</span>Ligação inviável</span>
    </div>
  </section>
</template>

<style scoped>
.map-panel {
  display: flex;
  flex-direction: column;
  gap: 0.75rem;
}
.map-header {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  align-items: flex-start;
  gap: 0.75rem;
}
.map-title {
  display: inline-flex;
  align-items: center;
  gap: 0.45rem;
  margin: 0 0 0.25rem;
  font-size: 1.02rem;
}
.map-notice {
  margin: 0;
  font-size: 0.86rem;
}
.map-canvas-wrap {
  position: relative;
  border-radius: 0.5rem;
  overflow: hidden;
  border: 1px solid var(--c-border);
}
.map-canvas {
  width: 100%;
  height: 390px;
  background: var(--c-surface-subtle);
  z-index: 1;
}
.map-loading {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  background: rgba(255, 255, 255, 0.75);
  font-size: 0.9rem;
  font-weight: 600;
  color: var(--c-primary-text);
  z-index: 450;
}
.map-legend {
  display: flex;
  flex-wrap: wrap;
  gap: 0.5rem 1rem;
  font-size: 0.8rem;
  color: var(--c-text-muted);
}
.legend-item {
  display: inline-flex;
  align-items: center;
  gap: 0.4rem;
}
.legend-line {
  display: inline-block;
  width: 22px;
  height: 4px;
  border-radius: 2px;
}
.legend-line.bus-1 { background: #0f5ea8; }
.legend-line.bus-2 { background: #0d7a6d; }
.legend-line.walk {
  background: repeating-linear-gradient(90deg, #d97706 0 5px, transparent 5px 9px);
}
.legend-dot {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 18px;
  border-radius: 50%;
  font-size: 0.68rem;
  font-weight: 700;
  color: #fff;
}
.dot-origem { background: #15803d; }
.dot-destino { background: #1e3a8a; }
.dot-intermedia {
  width: 11px;
  height: 11px;
  background: #fff;
  border: 2px solid #0f5ea8;
}
.dot-transbordo { background: #0d7a6d; }
.dot-inviavel { background: #c62828; }

:deep(.map-pin-wrapper) {
  background: transparent;
  border: 0;
}
:deep(.map-pin) {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 26px;
  height: 26px;
  border-radius: 50%;
  font-size: 12px;
  font-weight: 700;
  color: #fff;
  border: 2px solid #fff;
  box-shadow: 0 2px 6px rgba(0, 0, 0, 0.35);
}
:deep(.pin-origem) { background: #15803d; }
:deep(.pin-destino) { background: #1e3a8a; }
:deep(.pin-transbordo) { background: #0d7a6d; }
:deep(.pin-aviso) { background: #d97706; }
:deep(.pin-inviavel) {
  background: #c62828;
  box-shadow: 0 0 0 4px rgba(198, 40, 40, 0.28), 0 2px 6px rgba(0, 0, 0, 0.4);
}
</style>
