package es.juntadeandalucia.bolsa.service;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Map;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;

import es.juntadeandalucia.bolsa.discovery.InputFileDiscoverer;
import es.juntadeandalucia.bolsa.util.ExcelUtils;

public class ImportacionInicialService {

    private final Path baseDir;
    private final Connection con;
    private final String cuerpo;
    private final String especialidad;
    private final InputFileDiscoverer discoverer = new InputFileDiscoverer();

    public ImportacionInicialService(Path baseDir, Connection con, String cuerpo, String especialidad) {
        this.baseDir = baseDir;
        this.con = con;
        this.cuerpo = cuerpo;
        this.especialidad = especialidad;
    }

    public ImportSummary ejecutarImportacion() throws Exception {
        ImportSummary summary = new ImportSummary();

        Path presentadosFile = discoverer.findPresentadosFile(baseDir);
        Path adjudicadosFile = findAdjudicadosFile(baseDir);

        summary.setPresentadosFileFound(presentadosFile != null);
        summary.setAdjudicadosFileFound(adjudicadosFile != null);

        insertarParametrosFijos();

        if (presentadosFile == null) {
            insertIncidencia(summary, "IMPORTACION", "presentados", null,
                    "No se ha encontrado presentados.xls o presentados.xlsx", "ERROR");
        } else {
            summary.setPresentadosInsertados(importarPresentados(presentadosFile, summary));
        }

        if (adjudicadosFile == null) {
            insertIncidencia(summary, "IMPORTACION", "adjudicados", null,
                    "No se ha encontrado adjudicados.xls o adjudicados.xlsx", "ERROR");
        } else {
            summary.setAdjudicadosInsertados(importarAdjudicados(adjudicadosFile, summary));
        }

        con.commit();
        return summary;
    }

    private Path findAdjudicadosFile(Path baseDir) throws IOException {
        try (var stream = java.nio.file.Files.list(baseDir)) {
            return stream
                    .filter(java.nio.file.Files::isRegularFile)
                    .filter(p -> {
                        String name = p.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
                        return name.equals("adjudicados.xls") || name.equals("adjudicados.xlsx");
                    })
                    .findFirst()
                    .orElse(null);
        }
    }

    private void insertarParametrosFijos() throws SQLException {
        try (PreparedStatement delete = con.prepareStatement("DELETE FROM param")) {
            delete.executeUpdate();
        }

        try (PreparedStatement ps = con.prepareStatement("INSERT INTO param(cuerpo, especialidad) VALUES (?, ?)");) {
            ps.setString(1, safe(cuerpo));
            ps.setString(2, safe(especialidad));
            ps.executeUpdate();
        }
    }

    private int importarPresentados(Path file, ImportSummary summary) throws IOException, SQLException {
        int insertadas = 0;

        try (Workbook wb = ExcelUtils.openWorkbook(file)) {
            Sheet sheet = wb.getSheetAt(0);
            Map<String, Integer> header = ExcelUtils.readHeaderMap(sheet.getRow(0));

            Integer colNif = header.get("nif");
            Integer colNombre = header.get("nombre");
            Integer colApellido1 = header.get("apellido1");
            Integer colApellido2 = header.get("apellido2");
            Integer colTelefono = header.get("telefono");
            Integer colEmail = header.get("email");
            Integer colProvincia = header.get("provincia");
            Integer colMunicipio = header.get("municipio");
            Integer colProceso = header.get("proceso");
            Integer colCuerpoExcel = header.get("cuerpo");

            if (colNif == null) {
                insertIncidencia(summary, "PRESENTADOS", file.getFileName().toString(), null,
                        "Falta columna obligatoria NIF", "ERROR");
                return 0;
            }

            String sql = """
                    INSERT INTO presentado(
                        nif, nombre, apellido1, apellido2, telefono, email, provincia, municipio, proceso, cuerpo_excel
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """;

            try (PreparedStatement ps = con.prepareStatement(sql)) {
                for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                    Row row = sheet.getRow(i);
                    if (row == null) {
                        continue;
                    }

                    String nif = ExcelUtils.getCellString(row, colNif);
                    if (isBlank(nif)) {
                        continue;
                    }

                    ps.setString(1, nif.trim());
                    ps.setString(2, ExcelUtils.getCellString(row, colNombre));
                    ps.setString(3, ExcelUtils.getCellString(row, colApellido1));
                    ps.setString(4, ExcelUtils.getCellString(row, colApellido2));
                    ps.setString(5, ExcelUtils.getCellString(row, colTelefono));
                    ps.setString(6, ExcelUtils.getCellString(row, colEmail));
                    ps.setString(7, ExcelUtils.getCellString(row, colProvincia));
                    ps.setString(8, ExcelUtils.getCellString(row, colMunicipio));
                    ps.setString(9, ExcelUtils.getCellString(row, colProceso));
                    ps.setString(10, ExcelUtils.getCellString(row, colCuerpoExcel));
                    ps.executeUpdate();
                    insertadas++;
                }
            }
        }

        return insertadas;
    }

    private int importarAdjudicados(Path file, ImportSummary summary) throws IOException, SQLException {
        int insertadas = 0;

        try (Workbook wb = ExcelUtils.openWorkbook(file)) {
            Sheet sheet = wb.getSheetAt(0);
            Map<String, Integer> header = ExcelUtils.readHeaderMap(sheet.getRow(0));

            Integer colDni = header.get("dni");
            Integer colCodigo = header.get("codigo_puesto");
            Integer colNumeroPlazas = header.get("n_plazas");
            Integer colProvincia = header.get("provincia");
            Integer colLocalidad = header.get("localidad");
            Integer colDestino = header.get("destino");
            Integer colOrganismo = header.get("consejeria_organismo");
            Integer colPersonas = header.get("personas_adjudicatarias");
            Integer colMotivo = header.get("motivo_de_ingreso");
            Integer colAgrupacion = header.get("tipo_de_agrupacion");
            Integer colDuracion = header.get("duracion");

            if (colDni == null) {
                insertIncidencia(summary, "ADJUDICADOS", file.getFileName().toString(), null,
                        "Falta columna obligatoria dni", "ERROR");
                return 0;
            }

            String sql = """
                    INSERT INTO adjudicado(
                        dni, codigo_puesto, numero_plazas, provincia, localidad, destino,
                        organismo, personas_adjudicatarias, motivo_ingreso, tipo_agrupacion, duracion
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """;

            try (PreparedStatement ps = con.prepareStatement(sql)) {
                for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                    Row row = sheet.getRow(i);
                    if (row == null) {
                        continue;
                    }

                    String dni = ExcelUtils.getCellString(row, colDni);
                    if (isBlank(dni)) {
                        continue;
                    }

                    ps.setString(1, dni.trim());
                    ps.setString(2, ExcelUtils.getCellString(row, colCodigo));
                    ps.setInt(3, parseIntegerOrZero(ExcelUtils.getCellString(row, colNumeroPlazas)));
                    ps.setString(4, ExcelUtils.getCellString(row, colProvincia));
                    ps.setString(5, ExcelUtils.getCellString(row, colLocalidad));
                    ps.setString(6, ExcelUtils.getCellString(row, colDestino));
                    ps.setString(7, ExcelUtils.getCellString(row, colOrganismo));
                    ps.setString(8, ExcelUtils.getCellString(row, colPersonas));
                    ps.setString(9, ExcelUtils.getCellString(row, colMotivo));
                    ps.setString(10, ExcelUtils.getCellString(row, colAgrupacion));
                    ps.setString(11, ExcelUtils.getCellString(row, colDuracion));
                    ps.executeUpdate();
                    insertadas++;
                }
            }
        }

        return insertadas;
    }

    private int parseIntegerOrZero(String value) {
        String s = safe(value);
        if (s.isBlank()) {
            return 0;
        }
        try {
            return Integer.parseInt(s.replace(".0", "").trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private void insertIncidencia(ImportSummary summary, String tipo, String fichero, String referencia,
                                  String descripcion, String severidad) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(
                "INSERT INTO incidencia(tipo, fichero, referencia, descripcion, severidad) VALUES (?, ?, ?, ?, ?)")) {
            ps.setString(1, tipo);
            ps.setString(2, fichero);
            ps.setString(3, referencia);
            ps.setString(4, descripcion);
            ps.setString(5, severidad);
            ps.executeUpdate();
        }
        summary.setIncidenciasInsertadas(summary.getIncidenciasInsertadas() + 1);
    }

    private boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private String safe(String s) {
        return s == null ? "" : s.trim();
    }

    public static class ImportSummary {
        private boolean presentadosFileFound;
        private boolean adjudicadosFileFound;
        private int presentadosInsertados;
        private int adjudicadosInsertados;
        private int incidenciasInsertadas;

        public boolean isPresentadosFileFound() {
            return presentadosFileFound;
        }

        public void setPresentadosFileFound(boolean presentadosFileFound) {
            this.presentadosFileFound = presentadosFileFound;
        }

        public boolean isAdjudicadosFileFound() {
            return adjudicadosFileFound;
        }

        public void setAdjudicadosFileFound(boolean adjudicadosFileFound) {
            this.adjudicadosFileFound = adjudicadosFileFound;
        }

        public int getPresentadosInsertados() {
            return presentadosInsertados;
        }

        public void setPresentadosInsertados(int presentadosInsertados) {
            this.presentadosInsertados = presentadosInsertados;
        }

        public int getAdjudicadosInsertados() {
            return adjudicadosInsertados;
        }

        public void setAdjudicadosInsertados(int adjudicadosInsertados) {
            this.adjudicadosInsertados = adjudicadosInsertados;
        }

        public int getIncidenciasInsertadas() {
            return incidenciasInsertadas;
        }

        public void setIncidenciasInsertadas(int incidenciasInsertadas) {
            this.incidenciasInsertadas = incidenciasInsertadas;
        }
    }
}
