package es.juntadeandalucia.bolsa.service;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

public class PdfCredencialesService {

    private final Connection con;

    public PdfCredencialesService(Connection con) {
        this.con = con;
    }

    public int generarCredenciales(Path baseDir) throws Exception {
        Path credencialesDir = baseDir.resolve("credenciales");
        Files.createDirectories(credencialesDir);

        int generados = 0;

        String sql = """
                SELECT
                    a.dni,
                    a.codigo_puesto,
                    a.provincia,
                    a.localidad,
                    a.destino,
                    a.organismo,
                    a.duracion,
                    a.motivo_ingreso,
                    a.tipo_agrupacion,
                    p.nombre,
                    p.apellido1,
                    p.apellido2,
                    p.telefono,
                    p.email,
                    pa.cuerpo,
                    pa.especialidad
                FROM adjudicado a
                LEFT JOIN presentado p
                    ON UPPER(TRIM(p.nif)) = UPPER(TRIM(a.dni))
                CROSS JOIN param pa
                ORDER BY a.organismo, a.dni
                """;

        try (PreparedStatement ps = con.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {

            while (rs.next()) {
                String dni = safe(rs.getString("dni"));
                String organismo = safe(rs.getString("organismo"));
                String motivoIngreso = safe(rs.getString("motivo_ingreso"));
                String nombrePlantilla = normalizarNombrePlantilla(motivoIngreso);

                Path organismoDir = credencialesDir.resolve(limpiarNombreArchivo(organismo));
                Path odtDir = organismoDir.resolve("odt");
                Path pdfDir = organismoDir.resolve("pdf");

                Files.createDirectories(odtDir);
                Files.createDirectories(pdfDir);

                Path odtSalida = odtDir.resolve(dni + ".odt");
                Path pdfSalida = pdfDir.resolve(dni + ".pdf");

                try {
                    Path plantillaOdt = resolverPlantilla(baseDir, nombrePlantilla);

                    Map<String, String> vars = new LinkedHashMap<>();
                    vars.put("nombre", nombreCompleto(
                            rs.getString("nombre"),
                            rs.getString("apellido1"),
                            rs.getString("apellido2")
                    ));
                    vars.put("dni", dni);
                    vars.put("cuerpo", safe(rs.getString("cuerpo")));
                    vars.put("especialidad", safe(rs.getString("especialidad")));
                    vars.put("denominacion", "");
                    vars.put("codigo", safe(rs.getString("codigo_puesto")));
                    vars.put("destino", safe(rs.getString("destino")));
                    vars.put("organismo", organismo);
                    vars.put("localidad", limpiarPuntoFinal(rs.getString("localidad")));
                    vars.put("duracion", valorDuracion(rs.getString("duracion")));
                    vars.put("tipo_agrupacion", safe(rs.getString("tipo_agrupacion")));
                    vars.put("motivo_ingreso", motivoIngreso);
                    vars.put("procedencia", "");
                    vars.put("subtipo_personal", "");
                    vars.put("tlf", safe(rs.getString("telefono")));
                    vars.put("mail", safe(rs.getString("email")));
                    vars.put("tipo", nombrePlantilla);
                    vars.put("fecha_firma", formatearFechaEspanol(LocalDate.now()));

                    generarOdtDesdePlantilla(plantillaOdt, odtSalida, vars);
                    convertirOdtAPdf(odtSalida, pdfSalida);

                    registrarResultado(
                            "CREDENCIAL",
                            dni,
                            organismo,
                            pdfSalida.toString(),
                            "OK",
                            null
                    );
                    generados++;

                } catch (Exception e) {
                    registrarResultado(
                            "CREDENCIAL",
                            dni,
                            organismo,
                            pdfSalida.toString(),
                            "ERROR",
                            e.getMessage()
                    );
                    System.err.println("[WARN] No se ha generado la credencial de " + dni + ": " + e.getMessage());
                }
            }
        }

        return generados;
    }

    private String limpiarPuntoFinal(String s) {
        String out = safe(s);
        while (out.endsWith(".")) {
            out = out.substring(0, out.length() - 1).trim();
        }
        return out;
    }

    private void generarOdtDesdePlantilla(Path plantillaOdt, Path odtSalida, Map<String, String> vars) throws IOException {
        try (ZipFile zipIn = new ZipFile(plantillaOdt.toFile());
             OutputStream fos = Files.newOutputStream(odtSalida);
             ZipOutputStream zipOut = new ZipOutputStream(fos, StandardCharsets.UTF_8)) {

            Enumeration<? extends ZipEntry> entries = zipIn.entries();

            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                ZipEntry nuevaEntrada = new ZipEntry(entry.getName());
                zipOut.putNextEntry(nuevaEntrada);

                try (InputStream is = zipIn.getInputStream(entry)) {
                    if ("content.xml".equals(entry.getName())) {
                        String content = new String(is.readAllBytes(), StandardCharsets.UTF_8);
                        content = aplicarPlantillaOdt(content, vars);
                        zipOut.write(content.getBytes(StandardCharsets.UTF_8));
                    } else {
                        is.transferTo(zipOut);
                    }
                }

                zipOut.closeEntry();
            }
        }
    }

    private String aplicarPlantillaOdt(String xml, Map<String, String> vars) {
        String out = xml;
        for (Map.Entry<String, String> e : vars.entrySet()) {
            out = out.replace("${" + e.getKey() + "}", escapeXml(e.getValue()));
        }
        return out;
    }

    private void convertirOdtAPdf(Path odtPath, Path pdfDestino) throws IOException, InterruptedException {
        Path outDir = pdfDestino.getParent();

        ProcessBuilder pb = new ProcessBuilder(
                resolverComandoLibreOffice(),
                "--headless",
                "--convert-to", "pdf",
                "--outdir", outDir.toAbsolutePath().toString(),
                odtPath.toAbsolutePath().toString()
        );

        pb.redirectErrorStream(true);
        Process p = pb.start();
        String salida;
        try (InputStream is = p.getInputStream()) {
            salida = new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }

        int exit = p.waitFor();
        if (exit != 0) {
            throw new IOException("LibreOffice devolvió código " + exit + ". Salida: " + salida);
        }

        Path pdfGenerado = outDir.resolve(cambiarExtensionA(odtPath.getFileName().toString(), ".pdf"));
        if (!Files.exists(pdfGenerado)) {
            throw new IOException("No se generó el PDF esperado: " + pdfGenerado);
        }

        if (!pdfGenerado.equals(pdfDestino)) {
            Files.move(pdfGenerado, pdfDestino, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private String resolverComandoLibreOffice() throws IOException {
        String configurado = System.getProperty("libreoffice.bin");
        if (configurado != null && !configurado.isBlank()) {
            Path p = Path.of(configurado);
            if (Files.exists(p)) {
                return p.toAbsolutePath().toString();
            }
            throw new IOException("No existe libreoffice.bin en la ruta indicada: " + configurado);
        }

        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);

        if (os.contains("win")) {
            String[] candidatos = {
                    "C:\\Program Files\\LibreOffice\\program\\soffice.exe",
                    "C:\\Program Files (x86)\\LibreOffice\\program\\soffice.exe",
                    "D:\\Portables\\LibreOffice\\program\\soffice.exe"
            };

            for (String c : candidatos) {
                if (Files.exists(Path.of(c))) {
                    return c;
                }
            }

            return "soffice.exe";
        }

        return "soffice";
    }

    private void registrarResultado(String tipo, String dni, String organismo, String archivo, String estado, String mensaje) throws Exception {
        try (PreparedStatement ps = con.prepareStatement(
                "INSERT INTO resultado_documento(tipo_documento, dni, organismo, archivo, estado, mensaje) VALUES (?, ?, ?, ?, ?, ?)")) {
            ps.setString(1, safe(tipo));
            ps.setString(2, safe(dni));
            ps.setString(3, safe(organismo));
            ps.setString(4, safe(archivo));
            ps.setString(5, safe(estado));
            ps.setString(6, safe(mensaje));
            ps.executeUpdate();
        }
    }

    private Path resolverPlantilla(Path baseDir, String plantillaBase) throws IOException {
        if (plantillaBase.isBlank()) {
            throw new IOException("Motivo de ingreso vacío");
        }

        try (DirectoryStream<Path> ds = Files.newDirectoryStream(baseDir, "*.odt")) {
            for (Path p : ds) {
                String nombre = p.getFileName().toString();
                if (nombre.equalsIgnoreCase(plantillaBase + ".odt")) {
                    return p;
                }
            }
        }

        throw new IOException("No existe la plantilla " + plantillaBase + ".odt en " + baseDir);
    }

    private String normalizarNombrePlantilla(String motivoIngreso) {
        return safe(motivoIngreso).replace('/', '-');
    }

    private String valorDuracion(String duracion) {
        String s = safe(duracion);
        return s.isBlank() ? "" : ", Duración: " + s;
    }

    private String nombreCompleto(String nombre, String apellido1, String apellido2) {
        StringBuilder sb = new StringBuilder();
        append(sb, nombre);
        append(sb, apellido1);
        append(sb, apellido2);
        return sb.toString().trim();
    }

    private void append(StringBuilder sb, String valor) {
        String s = safe(valor);
        if (!s.isBlank()) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(s);
        }
    }

    private String formatearFechaEspanol(LocalDate fecha) {
        Locale localeEs = new Locale("es", "ES");
        String mes = fecha.getMonth().getDisplayName(TextStyle.FULL, localeEs);
        return fecha.getDayOfMonth() + " de " + mes + " de " + fecha.getYear();
    }

    private String limpiarNombreArchivo(String nombre) {
        String s = safe(nombre);
        s = s.replaceAll("[\\\\/:*?\"<>|]", "_");
        s = s.replaceAll("\\s+", "_");
        return s.isBlank() ? "SIN_ORGANISMO" : s;
    }

    private String cambiarExtensionA(String nombre, String extension) {
        int i = nombre.lastIndexOf('.');
        if (i >= 0) {
            return nombre.substring(0, i) + extension;
        }
        return nombre + extension;
    }

    private String safe(String s) {
        return s == null ? "" : s.trim();
    }

    private String escapeXml(String s) {
        return safe(s)
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}