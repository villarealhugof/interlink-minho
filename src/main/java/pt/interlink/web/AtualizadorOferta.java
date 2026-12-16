package pt.interlink.web;

import com.fasterxml.jackson.databind.node.ObjectNode;
import pt.interlink.suporte.RepositorioOfertaGtfs;
import pt.interlink.suporte.VersoesOferta;
import java.io.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.nio.file.*;
import static pt.interlink.web.ComparacaoGtfs.assinatura;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static pt.interlink.web.FonteGtfs.FICHEIROS;

/** Um único publicador (web). A ordem de publicação fica no volume partilhado. */
final class AtualizadorOferta {
    record Oferta(RepositorioOfertaGtfs dados, CatalogoParagensGtfs catalogo) {
        String id() { return dados.ofertaVersion(); }
        boolean cobre(LocalDate data, String origem, String destino) {
            return dados.cobre(data) && catalogo.nomeParagem(origem) != null
                    && catalogo.nomeParagem(destino) != null;
        }
    }

    private static final long COOLDOWN_SUBMISSAO_SEG = 60;
    private final FonteGtfs fonte = new FonteGtfs();
    private final Map<String, FonteGtfs.Validadores> validadoresPorUrl = new ConcurrentHashMap<>();
    private volatile CatalogoMap.Recurso publicacao;
    private volatile String motivo;
    private Instant ultimaPublicacao;
    private final AtomicBoolean ocupado = new AtomicBoolean();
    private String url;
    private String tub;
    private volatile String origemAtiva = "Local";
    private volatile Map<String, String> resumoFontes = Map.of();
    private final Map<String, SelecaoOferta.MetadadosProvenienca> proveniencias = new ConcurrentHashMap<>();

    private boolean configurada() {
        return (url != null && !url.isBlank()) || (tub != null && !tub.isBlank());
    }
    private volatile Instant proxima;
    enum Resultado { ATUALIZADA, SEM_ALTERACOES, FALHA, EM_CURSO, SEM_FONTE }
    private final Path raiz;
    private final Path pastaBase;
    private final Oferta base;
    private final Clock clock;
    private final Map<String, Oferta> cache = new LinkedHashMap<>(4, .75f, true);
    private record Estado(List<String> ordem, Oferta ativa, Instant tentativa, Instant sucesso, String aviso) {}
    private volatile Estado estado;
    private String ultimaChave;
    private ObjectNode ultimaComparacao;
    private volatile ObjectNode ultimaConsulta;
    private long intervalo = 21600;

    AtualizadorOferta(Path raiz, Path pastaBase, Oferta base, Clock clock) throws IOException {
        this.raiz = raiz;
        this.pastaBase = pastaBase;
        this.base = base;
        this.clock = clock;
        ultimaPublicacao = GestaoDados.ultimaPublicacao(raiz);
        proveniencias.putAll(GestaoDados.proveniencias(raiz));
        Path indice = raiz.resolve("indice");
        List<String> ordem = Files.exists(indice) ? Files.readAllLines(indice) : List.of();
        Oferta ativa = ordem.isEmpty() ? base : obter(ordem.getFirst());
        if (proveniencias.containsKey(ativa.id())) {
            origemAtiva = proveniencias.get(ativa.id()).fonte();
        }
        estado = new Estado(ordem, ativa, null, null, "Atualidade por confirmar");
    }

    Oferta ativa() { return estado.ativa(); }

    ObjectNode painel(String comparar) {
        Estado e = estado;
        var ids = new LinkedHashSet<>(e.ordem);
        ids.add(base.id());
        ids.remove(e.ativa.id());
        String anterior = comparar == null || comparar.isBlank() ? ids.stream().findFirst().orElse(null) : comparar;
        if (anterior != null && !ids.contains(anterior)) throw new IllegalArgumentException("Versão desconhecida");
        Oferta referencia = null;
        String aviso = null;
        if (anterior != null) {
            try { referencia = obter(anterior); }
            catch (RuntimeException ex) { aviso = "Versão de referência indisponível."; }
        }
        var painel = GestaoDados.painel(raiz, e.ativa, referencia, ids);
        if (referencia != null) painel.set("comparacao", compararVersoes(referencia, e.ativa));
        if (ultimaConsulta != null) painel.set("consulta", ultimaConsulta);
        if (aviso != null) painel.put("aviso", aviso);
        descrever(painel, e.ativa);
        return painel;
    }

    boolean maisRecente(String id, LocalDate data, String origem, String destino) {
        Estado e = estado;
        return !id.equals(e.ativa.id()) && e.ativa.cobre(data, origem, destino);
    }

    synchronized Oferta obter(String id) {
        if (id == null) throw new IllegalArgumentException("Versão ausente");
        if (id.equals(base.id()) || id.equals(ServicoDemonstracaoWeb.OFERTA_OUTUBRO)) return base;
        if (cache.containsKey(id)) return cache.get(id);
        try {
            Oferta o = carregar(VersoesOferta.pasta(raiz, id), id);
            if (cache.size() >= 3) cache.remove(cache.keySet().iterator().next());
            cache.put(id, o);
            return o;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Oferta carregar(Path pasta, String id) throws IOException {
        var dados = RepositorioOfertaGtfs.carregarDePasta(pasta, id);
        var catalogo = CatalogoParagensGtfs.carregarDePastaGtfs(pasta);
        catalogo.validar(dados);
        return new Oferta(dados, catalogo);
    }

    String escolher(LocalDate data, String origem, String destino) {
        return escolherComExplicacao(data, origem, destino, null).versao();
    }

    SelecaoOferta.DecisaoOferta escolherComExplicacao(
            LocalDate data, String origem, String destino, pt.interlink.realtime.CapturaRealtime capturaRt) {
        return SelecaoOferta.selecionar(candidatasOrdenadas(), data, origem, destino, capturaRt);
    }

    ObjectNode explicarOferta(
            String versao, LocalDate data, String origem, String destino, pt.interlink.realtime.CapturaRealtime capturaRt) {
        Estado e = estado;
        Oferta escolhida = null;
        Path pastaEscolhida = null;
        try {
            escolhida = obter(versao);
            pastaEscolhida = pasta(escolhida);
        } catch (RuntimeException ignored) {
            // Oferta histórica indisponível em disco.
        }
        return SelecaoOferta.explicarPersistida(
                versao,
                escolhida,
                pastaEscolhida,
                e.ativa,
                provenienciaDe(versao),
                provenienciaDe(e.ativa.id()),
                data,
                origem,
                destino,
                capturaRt
        );
    }

    Oferta ofertaAnterior() {
        Estado e = estado;
        var ids = new LinkedHashSet<>(e.ordem);
        ids.add(base.id());
        ids.remove(e.ativa.id());
        for (String id : ids) {
            try { return obter(id); }
            catch (RuntimeException ignored) { }
        }
        return null;
    }

    Path pastaDaVersao(String id) {
        if (id == null || id.equals(base.id()) || id.equals(ServicoDemonstracaoWeb.OFERTA_OUTUBRO)) return pastaBase;
        return VersoesOferta.pasta(raiz, id);
    }

    com.fasterxml.jackson.databind.JsonNode ultimoHistorico() {
        var ultimo = GestaoDados.ultimoRegistoHistorico(raiz);
        if (ultimo == null) return null;
        var arr = new com.fasterxml.jackson.databind.ObjectMapper().createArrayNode();
        arr.add(ultimo);
        return arr;
    }

    private SelecaoOferta.MetadadosProvenienca provenienciaDe(String id) {
        var meta = proveniencias.get(id);
        if (meta != null) return meta;
        if (id.equals(estado.ativa.id()) && publicacao != null) {
            return new SelecaoOferta.MetadadosProvenienca(origemAtiva, publicacao.nome(), publicacao.publicado());
        }
        if (id.equals(base.id())) {
            return new SelecaoOferta.MetadadosProvenienca("Oferta local", id, null);
        }
        return SelecaoOferta.MetadadosProvenienca.local(id);
    }

    private List<SelecaoOferta.CandidataOferta> candidatasOrdenadas() {
        Estado e = estado;
        List<SelecaoOferta.CandidataOferta> lista = new ArrayList<>();
        Set<String> vistas = new HashSet<>();
        lista.add(new SelecaoOferta.CandidataOferta(
                e.ativa, pasta(e.ativa), true, 0, provenienciaDe(e.ativa.id())));
        vistas.add(e.ativa.id());
        int pos = 1;
        for (String id : e.ordem) {
            if (!vistas.add(id)) continue;
            try {
                Oferta o = obter(id);
                lista.add(new SelecaoOferta.CandidataOferta(o, pasta(o), false, pos++, provenienciaDe(id)));
            } catch (RuntimeException ex) {
                System.err.println("Oferta histórica indisponível: " + id);
            }
        }
        if (vistas.add(base.id())) {
            lista.add(new SelecaoOferta.CandidataOferta(base, pastaBase, false, pos, provenienciaDe(base.id())));
        }
        return lista;
    }

    void descrever(ObjectNode raizJson, Oferta oferta) {
        Estado e = estado;
        ObjectNode info = raizJson.putObject("gtfs");
        var recurso = publicacao;
        info.put("fonte", origemAtiva);
        var fontes = info.putObject("fontes");
        resumoFontes.forEach(fontes::put);
        if (recurso != null) {
            info.put("recurso", recurso.nome());
            if (recurso.publicado() != null) info.put("publicacao", recurso.publicado().toString());
        }
        info.put("configurada", configurada());
        info.put("emCurso", ocupado.get());
        info.put("simulacao", Boolean.parseBoolean(System.getenv("GTFS_SIMULACAO")));
        if (proxima != null) info.put("proxima", proxima.toString());
        info.put("inicio", oferta.dados.inicio().toString());
        info.put("fim", oferta.dados.fim().toString());
        if (e.tentativa != null) info.put("tentativa", e.tentativa.toString());
        if (e.sucesso != null) info.put("verificacao", e.sucesso.toString());
        if (e.ativa != oferta) info.put("aviso", "Oferta em atualização");
        else if (e.aviso != null) info.put("aviso", e.aviso);
        else if (e.sucesso.plusSeconds(intervalo + 60).isBefore(clock.instant()))
            info.put("aviso", "Verificação em atraso");
        info.put("cobreHoje", oferta.dados.cobre(LocalDate.now(clock.withZone(ZoneId.of("Europe/Lisbon")))));
    }

    void iniciar() {
        url = System.getenv("GTFS_URL");
        tub = Boolean.parseBoolean(System.getenv("GTFS_SIMULACAO")) ? null : System.getenv("GTFS_TUB_URL");
        if (!configurada()) return;
        intervalo = Math.max(1, Long.parseLong(System.getenv().getOrDefault("GTFS_INTERVALO_SEG", "21600")));
        var executor = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("gtfs").factory());
        executor.scheduleWithFixedDelay(() -> {
            verificarAgora();
            proxima = clock.instant().plusSeconds(intervalo);
        }, 0, intervalo, TimeUnit.SECONDS);
    }

    void antesDaAnalise() {
        if (!configurada()) return;
        Instant ultimaTentativa = estado.tentativa();
        if (ultimaTentativa != null
                && Duration.between(ultimaTentativa, clock.instant()).getSeconds() < COOLDOWN_SUBMISSAO_SEG) {
            return;
        }
        // A aquisição acontece antes de criar a MSG01 e iniciar o prazo da pipeline.
        if (verificarAgora() == Resultado.EM_CURSO) {
            synchronized (ocupado) {
                try {
                    while (ocupado.get()) ocupado.wait();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Verificação interrompida", ex);
                }
            }
        }
    }

    Resultado verificarAgora() {
        return configurada() ? verificar(url, tub) : Resultado.SEM_FONTE;
    }

    Resultado verificar(String url) {
        return verificar(url, null);
    }

    Resultado verificar(String url, String tub) {
        if (!ocupado.compareAndSet(false, true)) return Resultado.EM_CURSO;
        try {
            motivo = null;
            Resultado r = atualizar(url, tub);
            GestaoDados.registar(raiz, estado.tentativa, r, estado.ativa.id(), publicacao, origemAtiva, motivo);
            return r;
        } finally {
            synchronized (ocupado) {
                ocupado.set(false);
                ocupado.notifyAll();
            }
        }
    }

    private Resultado atualizar(String url, String tub) {
        Instant tentativa = clock.instant();
        var fontes = new FontesHorarios();
        try {
            fontes.consultar(tub, "TUB · Rede TUB", fonte, publicacao, validadoresPorUrl);
            if (url != null && !url.equals(tub))
                fontes.consultar(url, url.startsWith("map:") ? "MAP · Braga" : "Fonte direta",
                        fonte, publicacao, validadoresPorUrl);
            for (var candidata : fontes.porData()) {
                try {
                    var r = publicar(candidata, tentativa);
                    origemAtiva = candidata.origem();
                    proveniencias.put(estado.ativa.id(), new SelecaoOferta.MetadadosProvenienca(
                            candidata.origem(), candidata.recurso().nome(), candidata.recurso().publicado()));
                    resumoFontes = fontes.resumo(candidata);
                    motivo = fontes.aviso();
                    if (motivo != null) {
                        var e = estado;
                        estado = new Estado(e.ordem, e.ativa, tentativa, e.sucesso,
                                "Verificação parcial. " + motivo);
                    }
                    return r;
                } catch (InterruptedException ex) {
                    throw ex;
                } catch (Exception ex) {
                    fontes.falhou(candidata.origem(), FontesHorarios.erro(ex));
                }
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            fontes.falhou("Consulta", "Interrompida");
        }
        resumoFontes = fontes.resumo(null);
        motivo = fontes.aviso();
        Estado e = estado;
        estado = new Estado(e.ordem, e.ativa, tentativa, e.sucesso,
                "Falha na atualização. Mantém-se a última oferta válida.");
        return Resultado.FALHA;
    }

    private Resultado publicar(FontesHorarios.Candidata candidata, Instant tentativa) throws Exception {
        var recurso = candidata.recurso();
        if (ultimaPublicacao != null && recurso.publicado() != null
                && recurso.publicado().isBefore(ultimaPublicacao))
            throw new IOException("Publicação anterior à já aceite");
        Files.createDirectories(raiz);
        Path tmp = Files.createTempDirectory(raiz, "entrada-");
        try {
            FonteGtfs.Validadores resposta;
            if (candidata.direta()) {
                var pacote = candidata.descarga();
                if (pacote != null) FonteGtfs.extrair(pacote.bytes(), tmp);
                resposta = pacote == null ? null : pacote.validadores();
            } else {
                var val = recurso.equals(publicacao) ? validadoresPorUrl.get(recurso.url()) : null;
                resposta = fonte.obter(recurso.url(), tmp, val);
            }
            if (resposta == null) {
                publicacao = recurso;
                estado = new Estado(estado.ordem, estado.ativa, tentativa, clock.instant(), null);
                return Resultado.SEM_ALTERACOES;
            }
            for (String nome : FICHEIROS) {
                if (!Files.isRegularFile(tmp.resolve(nome))) {
                    ultimaConsulta = ComparacaoGtfs.comparar(pasta(estado.ativa), tmp);
                    throw new NoSuchFileException(nome);
                }
            }
            String id = "gtfs-" + assinatura(tmp);
            if (id.equals("gtfs-" + assinatura(pastaBase))) id = base.id();
            Oferta nova = estado.ativa;
            List<String> ordem = estado.ordem;
            if (!id.equals(nova.id())) {
                if (recurso.publicado() == null && ultimaPublicacao != null)
                    throw new IOException("Data de publicação por confirmar");
                ObjectNode relatorio = ComparacaoGtfs.comparar(pasta(nova), tmp);
                relatorio.put("referencia", nova.id());
                ultimaConsulta = relatorio;
                if (!relatorio.path("erros").isEmpty())
                    throw new IllegalArgumentException("Conjunto de ficheiros incompatível");
                nova = id.equals(base.id()) ? base : carregar(tmp, id);
                if (nova.dados.fim().isBefore(estado.ativa.dados.inicio()))
                    throw new IOException("Calendário anterior ao ativo");
                if (!id.equals(base.id())) {
                    Path pasta = VersoesOferta.pasta(raiz, id);
                    if (!Files.exists(pasta)) Files.move(tmp, pasta, StandardCopyOption.ATOMIC_MOVE);
                    else if (!id.equals("gtfs-" + assinatura(pasta))) throw new IOException("Versão danificada");
                }
                ordem = new ArrayList<>(ordem);
                ordem.remove(id);
                ordem.addFirst(id);
                Path ficheiro = Files.createTempFile(raiz, "indice-", ".tmp");
                try {
                    Files.write(ficheiro, ordem);
                    Files.move(ficheiro, raiz.resolve("indice"), StandardCopyOption.ATOMIC_MOVE,
                            StandardCopyOption.REPLACE_EXISTING);
                } finally {
                    Files.deleteIfExists(ficheiro);
                }
            }
            boolean mudou = !nova.id().equals(estado.ativa.id());
            if (!mudou) {
                ObjectNode iguais = compararVersoes(nova, nova);
                iguais.put("referencia", nova.id());
                ultimaConsulta = iguais;
            }
            estado = new Estado(ordem, nova, tentativa, clock.instant(), null);
            publicacao = recurso;
            if (recurso.publicado() != null) ultimaPublicacao = recurso.publicado();
            if (resposta != null) validadoresPorUrl.put(resposta.url(), resposta);
            return mudou ? Resultado.ATUALIZADA : Resultado.SEM_ALTERACOES;
        } finally {
            limpar(tmp);
        }
    }

    private Path pasta(Oferta o) {
        return o.id().equals(base.id()) ? pastaBase : VersoesOferta.pasta(raiz, o.id());
    }

    private static void limpar(Path tmp) throws IOException {
        for (String nome : FICHEIROS) Files.deleteIfExists(tmp.resolve(nome));
        Files.deleteIfExists(tmp);
    }

    private synchronized ObjectNode compararVersoes(Oferta antes, Oferta depois) {
        String chave = antes.id() + "/" + depois.id();
        if (!chave.equals(ultimaChave)) {
            try {
                ultimaComparacao = ComparacaoGtfs.comparar(pasta(antes), pasta(depois));
                ultimaChave = chave;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return ultimaComparacao.deepCopy();
    }

    ObjectNode analisarZip(byte[] bytes) throws IOException {
        Path tmp = Files.createTempDirectory("gtfs-comparar-");
        try {
            FonteGtfs.extrair(bytes, tmp);
            var anterior = estado.ativa;
            var relatorio = ComparacaoGtfs.comparar(pasta(anterior), tmp);
            relatorio.put("referencia", anterior.id());
            relatorio.put("inicioAnterior", anterior.dados.inicio().toString());
            relatorio.put("fimAnterior", anterior.dados.fim().toString());
            if (relatorio.path("erros").isEmpty()) {
                try {
                    var nova = carregar(tmp, "PREVIA");
                    relatorio.put("inicio", nova.dados.inicio().toString());
                    relatorio.put("fim", nova.dados.fim().toString());
                    relatorio.put("cobreHoje", nova.dados.cobre(LocalDate.now(clock.withZone(ZoneId.of("Europe/Lisbon")))));
                    relatorio.put("calendario", nova.dados.inicio().isAfter(anterior.dados.fim()) ? "Posterior"
                            : nova.dados.fim().isBefore(anterior.dados.inicio()) ? "Anterior"
                            : "Períodos coincidentes ou sobrepostos");
                } catch (RuntimeException e) {
                    relatorio.withArray("erros").add("Falha na validação de serviços, viagens ou horários.");
                }
            }
            return relatorio;
        } finally {
            limpar(tmp);
        }
    }
}
