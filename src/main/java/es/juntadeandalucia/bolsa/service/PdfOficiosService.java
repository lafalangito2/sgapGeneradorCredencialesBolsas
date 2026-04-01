package es.juntadeandalucia.bolsa.service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

public class PdfOficiosService {

    private final Connection con;

    public PdfOficiosService(Connection con) {
        this.con = con;
    }

    public int generarOficios(Path baseDir) throws Exception {
        Path plantilla = baseDir.resolve("OFICIO.odt");
        if (!Files.exists(plantilla)) {
            throw new IOException("No existe OFICIO.odt en " + baseDir);
        }

        Path credencialesDir = baseDir.resolve("credenciales");
        Files.createDirectories(credencialesDir);

        List<String> organismos = cargarOrganismos();
        int generados = 0;

        for (String organismo : organismos) {
            List<FilaOficio> filas = cargarFilasOrganismo(organismo);
            if (filas.isEmpty()) {
                continue;
            }

            FilaOficio cabecera = filas.get(0);

            Map<String, String> varsCabecera = new LinkedHashMap<>();
            varsCabecera.put("cuerpo", safe(cabecera.cuerpo));
            varsCabecera.put("especialidad", safe(cabecera.especialidad));
            varsCabecera.put("codigo", safe(cabecera.codigo));
            varsCabecera.put("localidad", safe(cabecera.localidad));
            varsCabecera.put("destino", safe(cabecera.destino));
            varsCabecera.put("nombre", safe(cabecera.nombre));

            String contentXml = readZipEntry(plantilla, "content.xml");
            contentXml = reemplazarFilaPlantilla(contentXml, filas);
            contentXml = aplicarVariables(contentXml, varsCabecera);

            String nombreBase = normalizarNombreArchivo(organismo);

            Path organismoDir = credencialesDir.resolve(sanitizarNombreDirectorio(organismo));
            Path oficioDir = organismoDir.resolve("oficio");
            Files.createDirectories(oficioDir);

            Path odtSalida = oficioDir.resolve(nombreBase + ".odt");
            Path pdfSalida = oficioDir.resolve(nombreBase + ".pdf");

            try {
                crearOdtDesdePlantilla(plantilla, odtSalida, contentXml);

                convertirOdtAPdf(odtSalida, oficioDir);

                Path pdfConvertido = oficioDir.resolve(cambiarExtension(odtSalida.getFileName().toString(), ".pdf"));
                if (!Files.exists(pdfConvertido)) {
                    throw new IOException("No se ha generado el PDF esperado: " + pdfConvertido.getFileName());
                }

                if (!pdfConvertido.equals(pdfSalida)) {
                    Files.move(pdfConvertido, pdfSalida, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }

                registrarResultado(
                        "OFICIO_ODT",
                        null,
                        organismo,
                        odtSalida.toString(),
                        "OK",
                        null
                );

                registrarResultado(
                        "OFICIO_PDF",
                        null,
                        organismo,
                        pdfSalida.toString(),
                        "OK",
                        null
                );

                generados++;

            } catch (Exception e) {
                registrarResultado(
                        "OFICIO_ODT",
                        null,
                        organismo,
                        odtSalida.toString(),
                        "ERROR",
                        e.getMessage()
                );

                registrarResultado(
                        "OFICIO_PDF",
                        null,
                        organismo,
                        pdfSalida.toString(),
                        "ERROR",
                        e.getMessage()
                );

                System.err.println("[WARN] No se ha generado el oficio de " + organismo + ": " + e.getMessage());
            }
        }

        return generados;
    }

    private void registrarResultado(String tipo, String dni, String organismo, String archivo, String estado, String mensaje) throws Exception {
        try (PreparedStatement ps = con.prepareStatement(
                "INSERT INTO resultado_documento(tipo_documento, dni, organismo, archivo, estado, mensaje) VALUES (?, ?, ?, ?, ?, ?)")) {
            ps.setString(1, tipo);
            ps.setString(2, safe(dni));
            ps.setString(3, safe(organismo));
            ps.setString(4, safe(archivo));
            ps.setString(5, safe(estado));
            ps.setString(6, safe(mensaje));
            ps.executeUpdate();
        }
    }

    private List<String> cargarOrganismos() throws Exception {
        String sql = """
                SELECT DISTINCT TRIM(COALESCE(organismo, '')) AS organismo
                FROM adjudicado
                WHERE TRIM(COALESCE(organismo, '')) <> ''
                ORDER BY TRIM(COALESCE(organismo, ''))
                """;

        List<String> organismos = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                organismos.add(safe(rs.getString("organismo")));
            }
        }
        return organismos;
    }

    private List<FilaOficio> cargarFilasOrganismo(String organismo) throws Exception {
        String sql = """
                SELECT
                    a.dni,
                    a.codigo_puesto,
                    a.provincia,
                    a.localidad,
                    a.destino,
                    a.motivo_ingreso,
                    a.duracion,
                    p.nombre,
                    p.apellido1,
                    p.apellido2,
                    pa.cuerpo,
                    pa.especialidad
                FROM adjudicado a
                LEFT JOIN presentado p ON UPPER(TRIM(p.nif)) = UPPER(TRIM(a.dni))
                CROSS JOIN param pa
                WHERE TRIM(COALESCE(a.organismo, '')) = TRIM(?)
                ORDER BY a.codigo_puesto, p.apellido1, p.apellido2, p.nombre
                """;

        List<FilaOficio> filas = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, organismo);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    FilaOficio fila = new FilaOficio();
                    fila.dni = safe(rs.getString("dni"));
                    fila.codigo = safe(rs.getString("codigo_puesto"));
                    fila.provincia = safe(rs.getString("provincia"));
                    fila.localidad = safe(rs.getString("localidad"));
                    fila.destino = safe(rs.getString("destino"));
                    fila.nombre = nombreCompletoInverso(
                            rs.getString("nombre"),
                            rs.getString("apellido1"),
                            rs.getString("apellido2")
                    );
                    fila.cuerpo = safe(rs.getString("cuerpo"));
                    fila.especialidad = safe(rs.getString("especialidad"));
                    fila.motivoIngreso = safe(rs.getString("motivo_ingreso"));
                    fila.duracion = valorDuracion(rs.getString("duracion"));
                    filas.add(fila);
                }
            }
        }
        return filas;
    }

    private String nombreCompletoInverso(String nombre, String apellido1, String apellido2) {
        String ap1 = safe(apellido1);
        String ap2 = safe(apellido2);
        String nom = safe(nombre);

        StringBuilder sb = new StringBuilder();
        if (!ap1.isBlank()) {
            sb.append(ap1);
        }
        if (!ap2.isBlank()) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(ap2);
        }
        if (!nom.isBlank()) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(nom);
        }
        return sb.toString();
    }

    private String reemplazarFilaPlantilla(String contentXml, List<FilaOficio> filas) throws IOException {
        int ini = localizarInicioFilaPlantilla(contentXml);
        int fin = localizarFinFila(contentXml, ini);

        if (ini < 0 || fin < 0 || fin <= ini) {
            throw new IOException("No se ha encontrado en content.xml la fila plantilla con ${codigo}/${localidad}/${destino}/${nombre}");
        }

        String filaPlantilla = contentXml.substring(ini, fin);

        StringBuilder filasGeneradas = new StringBuilder();
        for (FilaOficio fila : filas) {
            Map<String, String> vars = new LinkedHashMap<>();
            vars.put("codigo", fila.codigo);
            vars.put("localidad", fila.localidad);
            vars.put("destino", fila.destino);
            vars.put("nombre", fila.nombre);
            vars.put("provincia", fila.provincia);
            vars.put("duracion", fila.duracion);
            vars.put("motivo_ingreso", fila.motivoIngreso);

            String filaXml = aplicarVariables(filaPlantilla, vars);
            filasGeneradas.append(filaXml);
        }

        return contentXml.substring(0, ini) + filasGeneradas + contentXml.substring(fin);
    }

    private int localizarInicioFilaPlantilla(String xml) {
        String[] anclas = {
                "${codigo}",
                "${localidad}",
                "${destino}",
                "${nombre}"
        };

        int pos = -1;
        for (String ancla : anclas) {
            pos = xml.indexOf(ancla);
            if (pos >= 0) {
                break;
            }
        }

        if (pos < 0) {
            return -1;
        }

        return xml.lastIndexOf("<table:table-row", pos);
    }

    private int localizarFinFila(String xml, int inicioFila) {
        if (inicioFila < 0) {
            return -1;
        }
        int fin = xml.indexOf("</table:table-row>", inicioFila);
        if (fin < 0) {
            return -1;
        }
        return fin + "</table:table-row>".length();
    }

    private String aplicarVariables(String contentXml, Map<String, String> vars) {
        String out = contentXml;
        for (Map.Entry<String, String> e : vars.entrySet()) {
            out = out.replace("${" + e.getKey() + "}", escapeXml(e.getValue()));
        }
        return out;
    }

    private void crearOdtDesdePlantilla(Path plantilla, Path outOdt, String nuevoContentXml) throws IOException {
        try (ZipInputStream zis = new ZipInputStream(Files.newInputStream(plantilla));
             ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(outOdt))) {

            ZipEntry entry;
            byte[] buffer = new byte[8192];

            while ((entry = zis.getNextEntry()) != null) {
                ZipEntry nueva = new ZipEntry(entry.getName());
                zos.putNextEntry(nueva);

                if ("content.xml".equals(entry.getName())) {
                    zos.write(nuevoContentXml.getBytes(StandardCharsets.UTF_8));
                } else {
                    int len;
                    while ((len = zis.read(buffer)) > 0) {
                        zos.write(buffer, 0, len);
                    }
                }

                zos.closeEntry();
                zis.closeEntry();
            }
        }
    }

    private void convertirOdtAPdf(Path odtPath, Path outDir) throws IOException, InterruptedException {
        String soffice = localizarSoffice();

        ProcessBuilder pb = new ProcessBuilder(
                soffice,
                "--headless",
                "--convert-to", "pdf",
                "--outdir", outDir.toAbsolutePath().toString(),
                odtPath.toAbsolutePath().toString()
        );

        pb.redirectErrorStream(true);
        Process p = pb.start();

        String salida;
        try (var is = p.getInputStream()) {
            salida = new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }

        int rc = p.waitFor();
        if (rc != 0) {
            throw new IOException("LibreOffice devolvió código " + rc + ". Salida: " + salida);
        }
    }

    private String localizarSoffice() throws IOException {
        String configurable = System.getProperty("libreoffice.soffice");
        if (configurable != null && !configurable.isBlank()) {
            Path p = Path.of(configurable.trim());
            if (Files.exists(p)) {
                return p.toAbsolutePath().toString();
            }
        }

        String[] candidatos = new String[] {
                "C:\\Program Files\\LibreOffice\\program\\soffice.exe",
                "C:\\Program Files (x86)\\LibreOffice\\program\\soffice.exe",
                "D:\\Portables\\LibreOffice\\program\\soffice.exe"
        };

        for (String candidato : candidatos) {
            Path p = Path.of(candidato);
            if (Files.exists(p)) {
                return p.toAbsolutePath().toString();
            }
        }

        throw new IOException("No se ha encontrado soffice.exe");
    }

    private String readZipEntry(Path zipPath, String entryName) throws IOException {
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(zipPath.toFile(), StandardCharsets.UTF_8)) {
            java.util.zip.ZipEntry entry = zip.getEntry(entryName);
            if (entry == null) {
                throw new IOException("No existe la entrada " + entryName + " en " + zipPath.getFileName());
            }
            try (var is = zip.getInputStream(entry)) {
                return new String(is.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
    }

    private String normalizarNombreArchivo(String nombre) {
        String out = safe(nombre);
        if (out.isBlank()) {
            return "OFICIO";
        }
        out = out.replaceAll("[\\\\/:*?\"<>|]", "_");
        out = out.replaceAll("\\s+", " ").trim();
        return out;
    }

    private String sanitizarNombreDirectorio(String nombre) {
        String out = safe(nombre);
        out = out.replaceAll("[\\\\/:*?\"<>|]", "_");
        out = out.replaceAll("\\s+", "_");
        return out.isBlank() ? "SIN_ORGANISMO" : out;
    }

    private String cambiarExtension(String nombre, String nuevaExtension) {
        int i = nombre.lastIndexOf('.');
        if (i >= 0) {
            return nombre.substring(0, i) + nuevaExtension;
        }
        return nombre + nuevaExtension;
    }

    private String valorDuracion(String duracion) {
        String s = safe(duracion);
        return s.isBlank() ? "sin determinar" : s;
    }

    private String safe(String s) {
        return s == null ? "" : s.trim();
    }

    private String escapeXml(String s) {
        return safe(s)
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private static class FilaOficio {
        private String dni;
        private String codigo;
        private String provincia;
        private String localidad;
        private String destino;
        private String nombre;
        private String cuerpo;
        private String especialidad;
        private String motivoIngreso;
        private String duracion;
    }
}