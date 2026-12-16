package pt.interlink.suporte;

/**
 * Utilitário para manipular horários no formato GTFS ({@code HH:MM:SS}).
 *
 * <p>Segundo a especificação GTFS e a secção 3.3 do documento M3, viagens que ultrapassam
 * a meia-noite podem ter horas iguais ou superiores a 24 (por exemplo, {@code 24:15:00}
 * ou {@code 25:05:30}). Por isso, não se usa {@code java.time.LocalTime.parse}, que rejeita
 * horas &ge; 24, convertendo-se diretamente para segundos desde as 00:00:00 do dia de serviço.</p>
 */
public final class TempoGtfs {

    private TempoGtfs() {
        // Classe utilitária; não deve ser instanciada.
    }

    /**
     * Converte um horário GTFS {@code HH:MM:SS} no número total de segundos desde o início do dia de serviço.
     *
     * @param horarioGtfs texto no formato {@code HH:MM:SS} (horas &ge; 0, minutos 0..59, segundos 0..59).
     * @return total de segundos equivalente.
     * @throws IllegalArgumentException se o formato for nulo ou inválido.
     */
    public static int paraSegundos(String horarioGtfs) {
        if (horarioGtfs == null || horarioGtfs.isBlank()) {
            throw new IllegalArgumentException("Horário GTFS ausente ou vazio.");
        }
        // Caminho frequente em B1 e B2. Evita alocar três substrings por horário GTFS.
        if (horarioGtfs.length() == 8 && horarioGtfs.charAt(2) == ':' && horarioGtfs.charAt(5) == ':') {
            int horas = par(horarioGtfs, 0);
            int minutos = par(horarioGtfs, 3);
            int segundos = par(horarioGtfs, 6);
            if (horas >= 0 && minutos >= 0 && minutos < 60 && segundos >= 0 && segundos < 60)
                return horas * 3600 + minutos * 60 + segundos;
        }
        String[] partes = horarioGtfs.trim().split(":", -1);
        if (partes.length != 3) {
            throw new IllegalArgumentException("Horário GTFS inválido (esperado HH:MM:SS): " + horarioGtfs);
        }

        int horas;
        int minutos;
        int segundos;
        try {
            horas = Integer.parseInt(partes[0]);
            minutos = Integer.parseInt(partes[1]);
            segundos = Integer.parseInt(partes[2]);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Componentes numéricos inválidos no horário GTFS: " + horarioGtfs, e);
        }

        if (horas < 0 || minutos < 0 || minutos > 59 || segundos < 0 || segundos > 59) {
            throw new IllegalArgumentException("Valores fora dos limites no horário GTFS: " + horarioGtfs);
        }

        long total = horas * 3600L + minutos * 60 + segundos;
        if (total > Integer.MAX_VALUE) throw new IllegalArgumentException("Horário GTFS demasiado grande");
        return (int) total;
    }

    private static int par(String texto, int i) {
        int a = texto.charAt(i) - '0', b = texto.charAt(i + 1) - '0';
        return a >= 0 && a <= 9 && b >= 0 && b <= 9 ? a * 10 + b : -1;
    }

    /**
     * Calcula a diferença em segundos entre a chegada da primeira viagem e a partida da segunda.
     *
     * <p>Um valor positivo indica tempo disponível antes da partida; um valor negativo indica
     * que a segunda viagem parte antes de a primeira chegar.</p>
     *
     * @param horaChegada horário GTFS de chegada da 1.ª viagem.
     * @param horaPartida horário GTFS de partida da 2.ª viagem.
     * @return {@code horaPartida - horaChegada} em segundos.
     */
    public static int diferencaSegundos(String horaChegada, String horaPartida) {
        return paraSegundos(horaPartida) - paraSegundos(horaChegada);
    }
}
