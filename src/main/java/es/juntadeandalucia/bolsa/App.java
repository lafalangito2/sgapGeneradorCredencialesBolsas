package es.juntadeandalucia.bolsa;

import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import es.juntadeandalucia.bolsa.db.ConnectionFactory;
import es.juntadeandalucia.bolsa.db.SchemaCreator;
import es.juntadeandalucia.bolsa.service.ImportacionInicialService;
import es.juntadeandalucia.bolsa.service.ImportacionInicialService.ImportSummary;
import es.juntadeandalucia.bolsa.service.PdfCredencialesService;
import es.juntadeandalucia.bolsa.service.PdfOficiosService;
import es.juntadeandalucia.bolsa.util.TeeOutputStream;

public class App {

    private static final String CUERPO = "A1.2003 - PRUEBAS";
    private static final String ESPECIALIDAD = "ESPECIALIDAD DE PRUEBAS";

    public static void main(String[] args) {
        Path baseDir = Paths.get("").toAbsolutePath().normalize();
        Path dbPath = baseDir.resolve("asignacion.sqlite");
        Path logPath = baseDir.resolve("ejecucion_generador.txt");

        PrintStream originalOut = System.out;
        PrintStream originalErr = System.err;

        try (OutputStream fileOut = Files.newOutputStream(logPath);
             TeeOutputStream teeOut = new TeeOutputStream(originalOut, fileOut);
             PrintStream dualPrint = new PrintStream(teeOut, true, "UTF-8")) {

            System.setOut(dualPrint);
            System.setErr(dualPrint);

            System.out.println("==================================================");
            System.out.println("INICIO PROCESO GENERACIÓN CREDENCIALES + OFICIOS");
            System.out.println("==================================================");
            System.out.println("[INFO] Directorio de ejecución: " + baseDir);
            System.out.println("[INFO] Base de datos SQLite: " + dbPath);
            System.out.println("[INFO] Log TXT: " + logPath);
            System.out.println("[INFO] Cuerpo fijo: " + CUERPO);
            System.out.println("[INFO] Especialidad fija: " + ESPECIALIDAD);

            try (var con = ConnectionFactory.create(dbPath)) {
                SchemaCreator.createSchema(con);
                System.out.println("[OK] Esquema SQLite preparado");

                ImportacionInicialService importService = new ImportacionInicialService(baseDir, con, CUERPO, ESPECIALIDAD);
                ImportSummary summary = importService.ejecutarImportacion();

                System.out.println("--------------------------------------------------");
                System.out.println("RESUMEN IMPORTACIÓN");
                System.out.println("--------------------------------------------------");
                System.out.println("Presentados encontrado:     " + yesNo(summary.isPresentadosFileFound()));
                System.out.println("Adjudicados encontrado:     " + yesNo(summary.isAdjudicadosFileFound()));
                System.out.println("Presentados insertados:     " + summary.getPresentadosInsertados());
                System.out.println("Adjudicados insertados:     " + summary.getAdjudicadosInsertados());
                System.out.println("Incidencias registradas:    " + summary.getIncidenciasInsertadas());
                System.out.println("--------------------------------------------------");

                PdfCredencialesService credencialesService = new PdfCredencialesService(con);
                int credenciales = credencialesService.generarCredenciales(baseDir);
                System.out.println("[OK] PDFs de credenciales generados: " + credenciales);

                PdfOficiosService oficiosService = new PdfOficiosService(con);
                int oficios = oficiosService.generarOficios(baseDir);
                System.out.println("[OK] PDFs de oficio generados: " + oficios);

                con.commit();
                System.out.println("[OK] Commit final realizado");
            }

            System.out.println("==================================================");
            System.out.println("FIN PROCESO");
            System.out.println("==================================================");

        } catch (Exception e) {
            try {
                System.setOut(originalOut);
                System.setErr(originalErr);
            } catch (Exception ignored) {
            }
            System.err.println("[ERROR] Error general en el proceso:");
            e.printStackTrace();
        } finally {
            try {
                System.setOut(originalOut);
                System.setErr(originalErr);
            } catch (Exception ignored) {
            }
        }
    }

    private static String yesNo(boolean value) {
        return value ? "SÍ" : "NO";
    }
}
