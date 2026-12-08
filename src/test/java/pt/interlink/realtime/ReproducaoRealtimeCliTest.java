
package pt.interlink.realtime;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ReproducaoRealtimeCliTest {

    private record Resultado(
            int codigoSaida,
            String texto
    ) {
    }

    private Resultado executar(String... argumentos)
            throws IOException, InterruptedException {

        String java = Path.of(
                System.getProperty("java.home"),
                "bin",
                "java"
        ).toString();

        List<String> comando = new ArrayList<>();

        comando.add(java);
        comando.add("-cp");
        comando.add(System.getProperty("java.class.path"));
        comando.add(ReproducaoRealtimeCli.class.getName());

        comando.addAll(List.of(argumentos));

        Process processo = new ProcessBuilder(comando)
                .redirectErrorStream(true)
                .start();

        String texto = new String(
                processo.getInputStream().readAllBytes(),
                StandardCharsets.UTF_8
        );

        int codigoSaida = processo.waitFor();

        return new Resultado(codigoSaida, texto);
    }

    @Test
    void apresentaResumoDaCaptura()
            throws Exception {

        Resultado resultado = executar();

        assertEquals(0, resultado.codigoSaida());

        assertTrue(resultado.texto().contains(
                "REPRODUCAO_CAPTURA_REAL_2026-10-19"
        ));

        assertTrue(resultado.texto().contains(
                "Atualizacoes de viagem: 70"
        ));

        assertTrue(resultado.texto().contains(
                "2026-10-19T16:27:08Z"
        ));

        assertTrue(resultado.texto().contains(
                "2026-10-19T17:27:08+01:00[Europe/Lisbon]"
        ));
    }

    @Test
    void consultaViagemEParagem()
            throws Exception {

        Resultado resultado = executar(
                "--trip", "85_27",
                "--stop", "275"
        );

        assertEquals(0, resultado.codigoSaida());

        assertTrue(resultado.texto().contains(
                "Viagem: 85_27"
        ));

        assertTrue(resultado.texto().contains(
                "Paragem: 275"
        ));

        assertTrue(resultado.texto().contains(
                "Sequencia: 19"
        ));

        assertTrue(resultado.texto().contains(
                "2026-10-19T18:00:26+01:00[Europe/Lisbon]"
        ));

        assertTrue(resultado.texto().contains(
                "Atualizacoes de paragem encontradas: 1"
        ));

        assertTrue(resultado.texto().contains(
                "Atraso chegada (s): SEM_DADOS"
        ));
    }

    @Test
    void consultaTodasAsViagensNaParagem275()
            throws Exception {

        Resultado resultado = executar(
                "--stop", "275"
        );

        assertEquals(0, resultado.codigoSaida());

        assertTrue(resultado.texto().contains(
                "Atualizacoes de viagem encontradas: 12"
        ));

        assertTrue(resultado.texto().contains(
                "Atualizacoes de paragem encontradas: 12"
        ));
    }

    @Test
    void consultaTodasAsParagensDaViagem()
            throws Exception {

        Resultado resultado = executar(
                "--trip", "85_27"
        );

        assertEquals(0, resultado.codigoSaida());

        assertTrue(resultado.texto().contains(
                "Atualizacoes de viagem encontradas: 1"
        ));

        assertTrue(resultado.texto().contains(
                "Atualizacoes de paragem encontradas: 43"
        ));
    }

    @Test
    void trataViagemInexistente()
            throws Exception {

        Resultado resultado = executar(
                "--trip", "INEXISTENTE"
        );

        assertEquals(0, resultado.codigoSaida());

        assertTrue(resultado.texto().contains(
                "Atualizacoes de viagem encontradas: 0"
        ));

        assertTrue(resultado.texto().contains(
                "Nenhum resultado para os filtros indicados."
        ));
    }

    @Test
    void rejeitaTripSemValor()
            throws Exception {

        Resultado resultado = executar("--trip");

        assertEquals(1, resultado.codigoSaida());

        assertTrue(resultado.texto().contains(
                "Indique um tripId valido."
        ));
    }

    @Test
    void rejeitaStopSemValor()
            throws Exception {

        Resultado resultado = executar("--stop");

        assertEquals(1, resultado.codigoSaida());

        assertTrue(resultado.texto().contains(
                "Indique um stopId valido."
        ));
    }

    @Test
    void rejeitaArgumentoDesconhecido()
            throws Exception {

        Resultado resultado = executar("--invalido");

        assertEquals(1, resultado.codigoSaida());

        assertTrue(resultado.texto().contains(
                "Argumento desconhecido"
        ));
    }

    @Test
    void rejeitaFiltroDuplicado()
            throws Exception {

        Resultado resultado = executar(
                "--trip", "85_27",
                "--trip", "90_260"
        );

        assertEquals(1, resultado.codigoSaida());
    }
}
