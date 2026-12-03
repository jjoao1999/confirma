package ao.confirma.simulacao;

import ao.confirma.motor.Config;
import ao.confirma.motor.Decisao;

import java.util.List;

/**
 * Calibração honesta: as versões são comparadas no conjunto de CALIBRAÇÃO (semente 2026);
 * a versão escolhida é medida uma única vez no conjunto de TESTE (semente 7777), que não serve para escolher nada.
 */
public final class Calibracao {

    static final long CALIBRACAO = 2026L, TESTE = 7777L;

    public static void main(String[] args) {
        System.out.println("versão | conjunto | burlas paradas | intercetadas | falsos alarmes (pausa ou mais) | só aviso");
        for (long semente : new long[]{CALIBRACAO, TESTE}) {
            List<SimuladorKianda.Gerado> dados = new SimuladorKianda(Config.V01, semente).gerar();
            for (Config cfg : Config.TODAS) {
                List<SimuladorKianda.Caso> casos = new SimuladorKianda(cfg, semente).avaliar(dados);
                var burlas = casos.stream().filter(SimuladorKianda.Caso::burla).toList();
                var legit = casos.stream().filter(c -> !c.burla()).toList();
                long paradas = burlas.stream().filter(c -> c.r().decisao().peloMenos(Decisao.CONFIRMAR)).count();
                long intercep = burlas.stream().filter(c -> c.r().decisao().peloMenos(Decisao.PAUSAR)).count();
                long falsos = legit.stream().filter(c -> c.r().decisao().peloMenos(Decisao.PAUSAR)).count();
                long avisos = legit.stream().filter(c -> c.r().decisao() == Decisao.AVISAR).count();
                System.out.printf("%-18s | %s | %3d/%d (%4.1f%%) | %3d (%4.1f%%) | %4d (%4.1f%%) | %4d (%4.1f%%)%n",
                        cfg.nome(), semente == CALIBRACAO ? "calibração" : "teste     ",
                        paradas, burlas.size(), 100.0 * paradas / burlas.size(), intercep, 100.0 * intercep / burlas.size(),
                        falsos, 100.0 * falsos / legit.size(), avisos, 100.0 * avisos / legit.size());
            }
        }
    }
}
