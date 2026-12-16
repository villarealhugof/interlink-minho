package pt.interlink;

import org.apache.camel.CamelContext;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.impl.DefaultCamelContext;

import pt.interlink.auditoria.RotaAuditoriaRecombinacao;
import pt.interlink.avaliacao.AvaliadorTransbordosB3;
import pt.interlink.avaliacao.RotaAvaliacaoB3;

import pt.interlink.classificacao.ClassificadorTransbordosB4;
import pt.interlink.classificacao.RotaClassificacaoB4;

import pt.interlink.pedido.PedidoCli;
import pt.interlink.pedido.RotaSubmissaoPedido;

import pt.interlink.persistencia.ConfiguracaoPostgres;
import pt.interlink.persistencia.RotaEstadoComp06;
import pt.interlink.persistencia.EtapaPipeline;
import pt.interlink.persistencia.RepositorioPipelinePostgres;
import pt.interlink.persistencia.ProcessadorPersistenciaComp06;
import pt.interlink.persistencia.RotaPersistenciaComp06;

import pt.interlink.pesquisa.PesquisadorAlternativasB2;
import pt.interlink.pesquisa.RotaPesquisaB2;

import pt.interlink.rejeitados.ConsumidorDiagnosticoRejeitados;
import pt.interlink.rejeitados.RotaDiagnosticoRejeitados;
import pt.interlink.rejeitados.RotaPublicacaoRejeitados;

import pt.interlink.selecao.SeletorServicosB1;
import pt.interlink.selecao.RotaSelecaoB1;

import pt.interlink.suporte.RepositorioOfertaGtfs;
import pt.interlink.suporte.RepositorioCriterios;
import pt.interlink.suporte.RepositorioGeografiaPedonal;

import pt.interlink.web.ServicoDemonstracaoWeb;
import pt.interlink.web.ServidorWebInterlink;

import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;

/**
 * Ponto de entrada dos componentes do Pipeline B.
 *
 * Permite executar cada componente num contentor Docker
 * independente, reutilizando a mesma imagem Java.
 */
public final class Pipeline {

    private Pipeline() {
    }

    public static void main(String[] args) throws Exception {

        String componente = args.length > 0
                ? args[0].toLowerCase(Locale.ROOT)
                : "b1";

        // COMP01: execução pontual da submissão de pedidos.
        if ("pedido".equals(componente)) {
            PedidoCli.main(
                    Arrays.copyOfRange(args, 1, args.length)
            );
            return;
        }

        String brokers = ambiente(
                "BROKERS", "localhost:9092"
        );

        Path dados = Path.of(
                ambiente("DADOS_DIR", "dados")
        );

        String ofertaVersion = ambiente(
                "OFERTA_VERSION", "TUB-2026-v1"
        );

        ConfiguracaoPostgres cfg = ConfiguracaoPostgres.deAmbiente();
        RepositorioPipelinePostgres repositorio = new RepositorioPipelinePostgres(cfg);

        // Interface Web de Demonstração + API HTTP (COMP01 e COMP06 — tarefas 26 a 28)
        if ("web".equals(componente)) {
            iniciarServidorWeb(brokers, dados, repositorio);
            return;
        }

        CamelContext contexto = new DefaultCamelContext();
        ProducerTemplate eventos = switch (componente) {
            case "b1", "b2", "b3", "b4" -> contexto.createProducerTemplate();
            default -> null;
        };
        RouteBuilder rota = switch (componente) {

            case "b1" -> {

                RepositorioOfertaGtfs oferta =
                        RepositorioOfertaGtfs.carregarDePasta(
                                dados.resolve("map"),
                                ofertaVersion
                        );

                SeletorServicosB1 seletor =
                        new SeletorServicosB1(Clock.systemUTC(), () -> java.util.UUID.randomUUID().toString(),
                                new pt.interlink.suporte.VersoesOferta(oferta,
                                        pt.interlink.suporte.VersoesOferta.raiz(dados))::obter);

                yield RotaSelecaoB1.criarParaKafka(
                        brokers,
                        seletor,
                        RotaEstadoComp06.emissor(EtapaPipeline.COMP02_B1, cfg, brokers, eventos)
                );
            }

            case "b2" -> {

                PesquisadorAlternativasB2 pesquisador =
                        new PesquisadorAlternativasB2(Clock.systemUTC(), () -> java.util.UUID.randomUUID().toString(),
                                RepositorioGeografiaPedonal.carregarDeFicheiro(dados.resolve("geografia_pedonal.json")));

                yield RotaPesquisaB2.criarParaKafka(
                        brokers,
                        pesquisador,
                        RotaEstadoComp06.emissor(EtapaPipeline.COMP03_B2, cfg, brokers, eventos)
                );
            }

            case "b3" -> {

                RepositorioCriterios criterios =
                        RepositorioCriterios.carregarDeFicheiro(
                                dados.resolve("criterios.json")
                        );

                RepositorioGeografiaPedonal geografia =
                        RepositorioGeografiaPedonal.carregarDeFicheiro(
                                dados.resolve("geografia_pedonal.json")
                        );

                AvaliadorTransbordosB3 avaliador =
                        new AvaliadorTransbordosB3(
                                criterios,
                                geografia
                        );

                yield RotaAvaliacaoB3.criarParaKafka(
                        brokers,
                        avaliador,
                        RotaEstadoComp06.emissor(EtapaPipeline.COMP04_B3, cfg, brokers, eventos)
                );
            }

            case "b4" -> {

                RepositorioCriterios criterios =
                        RepositorioCriterios.carregarDeFicheiro(
                                dados.resolve("criterios.json")
                        );

                ClassificadorTransbordosB4 classificador =
                        new ClassificadorTransbordosB4(
                                criterios
                        );

                yield RotaClassificacaoB4.criarParaKafka(
                        brokers,
                        classificador,
                        RotaEstadoComp06.emissor(EtapaPipeline.COMP05_B4, cfg, brokers, eventos)
                );
            }

            case "persistencia" -> {

                ProcessadorPersistenciaComp06 processador =
                        new ProcessadorPersistenciaComp06(
                                repositorio
                        );

                yield RotaPersistenciaComp06.criarParaKafka(
                        brokers,
                        processador
                );
            }

            case "publicador-rejeitados" ->
                    RotaPublicacaoRejeitados.criarParaKafkaComTimer(
                            brokers,
                            repositorio
                    );

            case "diagnostico-rejeitados" -> {

                ConsumidorDiagnosticoRejeitados consumidor =
                        new ConsumidorDiagnosticoRejeitados(
                                repositorio
                        );

                yield RotaDiagnosticoRejeitados.criarParaKafka(
                        brokers,
                        consumidor
                );
            }

            case "auditoria" -> RotaAuditoriaRecombinacao.criarParaKafka(
                    brokers,
                    ambiente("TOPICO_ENTRADA", "analise.transbordos-para-auditoria"),
                    ambiente("TOPICO_SAIDA", "analise.transbordos-avaliados"),
                    ambiente("GROUP_ID", RotaAuditoriaRecombinacao.GRUPO_PADRAO)
            );

            default -> throw new IllegalArgumentException(
                    "Componente desconhecido: " + componente
            );
        };


        CountDownLatch terminar = new CountDownLatch(1);

        Runtime.getRuntime().addShutdownHook(
                new Thread(() -> {
                    try {
                        if (eventos != null) eventos.close();
                    contexto.stop();
                    } catch (Exception e) {
                        System.err.println(
                                "Erro ao terminar o componente: "
                                        + e.getMessage()
                        );
                    } finally {
                        terminar.countDown();
                    }
                })
        );

        try {

            if ("persistencia".equals(componente)) {
                contexto.addRoutes(new RotaEstadoComp06(brokers, repositorio));
            }
            contexto.addRoutes(rota);
            contexto.start();

            System.out.println(
                    "Componente iniciado: " + componente
            );

            System.out.println(
                    "Kafka brokers: " + brokers
            );

            terminar.await();

        } finally {
            contexto.stop();
        }
    }

    private static void iniciarServidorWeb(
            String brokers,
            Path dados,
            RepositorioPipelinePostgres repositorio
    ) throws Exception {
        Path exemplos = Path.of(ambiente("EXEMPLOS_DIR", "exemplos"));
        Path assets = Path.of(ambiente("ASSETS_DIR", "assets"));
        int porta = Integer.parseInt(ambiente("WEB_PORT", "8080"));
        String modoEnvio = ambiente("WEB_MODO_ENVIO", "kafka").toLowerCase(Locale.ROOT);

        repositorio.inicializarEsquema();

        CamelContext contextoWeb = new DefaultCamelContext();
        ProducerTemplate producer;
        ServicoDemonstracaoWeb.EnviadorMsg01 enviador;

        if ("local".equals(modoEnvio)) {
            producer = null;
            enviador = ServicoDemonstracaoWeb.criarEnviadorPipelineLocal(
                    repositorio, dados, Clock.systemUTC()
            );
        } else {
            contextoWeb.addRoutes(RotaSubmissaoPedido.criarParaKafka(brokers));
            contextoWeb.start();
            producer = contextoWeb.createProducerTemplate();
            enviador = msg01 -> producer.sendBody(RotaSubmissaoPedido.URI_ENTRADA, msg01);
        }

        ServicoDemonstracaoWeb servicoWeb = new ServicoDemonstracaoWeb(
                repositorio,
                enviador,
                modoEnvio,
                dados,
                exemplos,
                Clock.systemUTC()
        );

        servicoWeb.iniciarAtualizacao();
        ServidorWebInterlink servidor = new ServidorWebInterlink(
                new InetSocketAddress("0.0.0.0", porta),
                servicoWeb,
                assets
        );

        CountDownLatch terminar = new CountDownLatch(1);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                servidor.close();
                if (producer != null) {
                    producer.close();
                }
                contextoWeb.stop();
            } catch (Exception e) {
                System.err.println("Erro ao encerrar servidor web: " + e.getMessage());
            } finally {
                terminar.countDown();
            }
        }));

        try {
            servidor.iniciar();
            System.out.println("Componente iniciado: web (http://localhost:" + servidor.porta() + ")");
            System.out.println("Modo de transporte COMP01: " + modoEnvio + " (brokers: " + brokers + ")");
            terminar.await();
        } finally {
            servidor.close();
            if (producer != null) {
                producer.close();
            }
            contextoWeb.stop();
        }
    }

    /**
     * Obtém uma variável de ambiente ou utiliza
     * o valor por omissão quando não está definida.
     */
    private static String ambiente(
            String nome,
            String valorPadrao
    ) {

        String valor = System.getenv(nome);

        return valor == null || valor.isBlank()
                ? valorPadrao
                : valor;
    }
}
