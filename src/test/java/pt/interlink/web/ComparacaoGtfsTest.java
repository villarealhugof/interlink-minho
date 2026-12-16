package pt.interlink.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.nio.file.*;
import java.time.Clock;
import java.util.zip.*;
import static org.junit.jupiter.api.Assertions.*;

class ComparacaoGtfsTest {
    @TempDir Path temp;
    private final Path mapa = Path.of("dados/map");

    @Test void comparaPorChaveENomeDeAtributo() throws Exception {
        Path a = Files.createDirectory(temp.resolve("a"));
        Path b = Files.createDirectory(temp.resolve("b"));
        Files.writeString(a.resolve("calendar.txt"),
                "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date\r\n" +
                "1,1,1,1,1,1,0,0,20260511,20261012\r\n2,0,0,0,0,0,1,1,20260511,20261012\r\n");
        Files.writeString(b.resolve("calendar.txt"),
                "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,end_date,start_date,extra\n" +
                "2,0,0,0,0,0,1,1,20261012,20260511,x\n1,1,1,1,1,1,0,0,20270331,20260511,x\n");
        var f = ComparacaoGtfs.comparar(a, b).path("ficheiros").get(0);
        assertEquals(1, f.path("alterados").asInt());
        assertEquals(1, f.path("campos").path("end_date").asInt());
        assertEquals("extra", f.path("novos").get(0).asText());
        assertEquals("Estrutura alterada", f.path("estado").asText());
        assertEquals(0, f.path("eliminados").asInt());
    }

    @Test void ficheirosComplementaresParticipamNaAssinatura() throws Exception {
        for (String nome : FonteGtfs.FICHEIROS) Files.copy(mapa.resolve(nome), temp.resolve(nome));
        assertEquals(10, FonteGtfs.FICHEIROS.size());
        String assinatura = ComparacaoGtfs.assinatura(mapa);
        var p = temp.resolve("agency.txt");
        Files.writeString(p, Files.readString(p).replace("\r\n", "\n").replace("\n", "\r\n"));
        assertEquals(assinatura, ComparacaoGtfs.assinatura(temp));
        Files.writeString(p, Files.readString(p).replace("Urbanos", "Urbanos de teste"));
        assertNotEquals(assinatura, ComparacaoGtfs.assinatura(temp));
        Files.delete(temp.resolve("fare_rules.txt"));
        var r = ComparacaoGtfs.comparar(mapa, temp);
        assertTrue(r.path("erros").toString().contains("fare_rules.txt"));
    }

    @Test void previaNaoPublicaEAssinalaCoordenadaInvalida() throws Exception {
        var base = new AtualizadorOferta.Oferta(
                pt.interlink.suporte.RepositorioOfertaGtfs.carregarDePasta(mapa, "TUB-2026-v1"),
                CatalogoParagensGtfs.carregarDePastaGtfs(mapa));
        var api = new AtualizadorOferta(temp, mapa, base, Clock.systemUTC());
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (String nome : FonteGtfs.FICHEIROS) {
                zip.putNextEntry(new ZipEntry("tub/" + nome));
                if (nome.equals("shapes.txt")) {
                    zip.write("shape_id,shape_pt_lat,shape_pt_lon,shape_pt_sequence\n1,95,0,1\n"
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                } else Files.copy(mapa.resolve(nome), zip);
                zip.closeEntry();
            }
        }
        var resultado = api.analisarZip(bytes.toByteArray());
        assertEquals(10, resultado.path("ficheiros").size());
        assertTrue(resultado.path("erros").toString().contains("shape_pt_lat"));
        assertSame(base, api.ativa());
        assertFalse(Files.exists(temp.resolve("indice")));
    }
}
