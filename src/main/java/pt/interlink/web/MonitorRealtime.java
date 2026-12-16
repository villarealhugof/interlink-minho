package pt.interlink.web;

import com.fasterxml.jackson.databind.node.ObjectNode;
import pt.interlink.realtime.*;
import java.time.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Apenas Trip Updates completos. Uma consulta HTTP bem sucedida não rejuvenesce a captura. */
final class MonitorRealtime {
    private final Clock clock;
    private final String url;
    private final long limite;
    private final FonteGtfs cliente = new FonteGtfs();
    private final AtomicBoolean ocupado = new AtomicBoolean();
    private FonteGtfs.Validadores validadores;
    private CatalogoMap.Recurso publicacao;
    private record Estado(CapturaRealtime captura, Instant tentativa, Instant sucesso, String erro, String nome) {}
    private volatile Estado estado = new Estado(null, null, null, null, null);

    MonitorRealtime(Clock clock, String url, long limite) {
        this.clock = clock;
        this.url = url;
        this.limite = limite;
    }

    private boolean configurada() { return url != null && !url.isBlank(); }

    void iniciar() {
        if (!configurada()) return;
        long intervalo = Long.parseLong(System.getenv().getOrDefault("GTFS_RT_INTERVALO_SEG", "30"));
        var executor = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("trip-updates").factory());
        executor.scheduleWithFixedDelay(this::verificar, 0, Math.max(10, intervalo), TimeUnit.SECONDS);
    }

    void verificarSeNecessario() {
        Instant ultima = estado.tentativa();
        if (ultima != null && Duration.between(ultima, clock.instant()).getSeconds() < 60) {
            return;
        }
        verificar();
    }

    void verificar() {
        if (!configurada() || !ocupado.compareAndSet(false, true)) return;
        var antes = estado;
        Instant t = clock.instant();
        try {
            var recurso = CatalogoMap.resolver(cliente, url, true);
            var resposta = cliente.transferir(recurso.url(), recurso.equals(publicacao) ? validadores : null, 8 * 1024 * 1024);
            var captura = antes.captura;
            if (resposta != null) {
                captura = new LeitorGtfsRealtime().lerCompleta(resposta.bytes(), "TRIP_UPDATES_TUB");
                var instante = captura.instanteCaptura();
                if (instante == null || instante.isAfter(clock.instant().plusSeconds(5))
                        || (antes.captura != null && instante.isBefore(antes.captura.instanteCaptura())))
                    throw new IllegalArgumentException("Instante de captura inválido ou anterior");
                publicacao = recurso;
                validadores = resposta.validadores();
            }
            estado = new Estado(captura, t, clock.instant(), null, recurso.nome());
        } catch (Exception ex) {
            if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
            estado = new Estado(antes.captura, t, antes.sucesso, "Falha na consulta de Trip Updates", antes.nome);
        } finally {
            ocupado.set(false);
        }
    }

    CapturaRealtime capturaValida() {
        var e = estado;
        var c = e.captura;
        if (c == null || e.erro != null || c.numeroAtualizacoes() <= 0) return null;
        long idade = Duration.between(c.instanteCaptura(), clock.instant()).getSeconds();
        return (idade >= -5 && idade <= limite) ? c : null;
    }

    CapturaRealtime descrever(ObjectNode raiz) {
        var e = estado;
        var n = raiz.putObject("realtime");
        n.put("limiteSeg", limite);
        if (e.tentativa != null) n.put("tentativa", e.tentativa.toString());
        if (e.sucesso != null) n.put("verificacao", e.sucesso.toString());
        if (e.nome != null) n.put("recurso", e.nome);
        if (e.erro != null) n.put("erro", e.erro);
        var c = e.captura;
        if (c == null) {
            n.put("estado", !configurada() ? "Fonte por configurar" :
                    e.erro == null ? "A aguardar verificação" : "Sem previsões");
            return null;
        }
        long idade = Duration.between(c.instanteCaptura(), clock.instant()).getSeconds();
        n.put("captura", c.instanteCaptura().toString()).put("idadeSeg", idade)
                .put("atualizacoes", c.numeroAtualizacoes());
        boolean valida = idade >= -5 && idade <= limite && e.erro == null && c.numeroAtualizacoes() > 0;
        n.put("utilizavel", valida);
        n.put("estado", valida ? "Captura recente" : idade > limite ? "Captura desatualizada" : "Sem previsões válidas");
        return valida ? c : null;
    }
}
