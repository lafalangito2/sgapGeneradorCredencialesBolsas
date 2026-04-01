package es.juntadeandalucia.bolsa.db;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

public final class SchemaCreator {

    private SchemaCreator() {
    }

    public static void createSchema(Connection con) throws SQLException {
        try (Statement st = con.createStatement()) {
            st.executeUpdate("DROP TABLE IF EXISTS resultado_documento");
            st.executeUpdate("DROP TABLE IF EXISTS incidencia");
            st.executeUpdate("DROP TABLE IF EXISTS param");
            st.executeUpdate("DROP TABLE IF EXISTS adjudicado");
            st.executeUpdate("DROP TABLE IF EXISTS presentado");

            st.executeUpdate("""
                CREATE TABLE presentado (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    nif TEXT NOT NULL,
                    nombre TEXT,
                    apellido1 TEXT,
                    apellido2 TEXT,
                    telefono TEXT,
                    email TEXT,
                    provincia TEXT,
                    municipio TEXT,
                    proceso TEXT,
                    cuerpo_excel TEXT
                )
            """);

            st.executeUpdate("""
                CREATE TABLE adjudicado (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    dni TEXT NOT NULL,
                    codigo_puesto TEXT,
                    numero_plazas INTEGER,
                    provincia TEXT,
                    localidad TEXT,
                    destino TEXT,
                    organismo TEXT,
                    personas_adjudicatarias TEXT,
                    motivo_ingreso TEXT,
                    tipo_agrupacion TEXT,
                    duracion TEXT
                )
            """);

            st.executeUpdate("""
                CREATE TABLE param (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    cuerpo TEXT,
                    especialidad TEXT
                )
            """);

            st.executeUpdate("""
                CREATE TABLE incidencia (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    tipo TEXT NOT NULL,
                    fichero TEXT,
                    referencia TEXT,
                    descripcion TEXT NOT NULL,
                    severidad TEXT NOT NULL
                )
            """);

            st.executeUpdate("""
                CREATE TABLE resultado_documento (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    tipo_documento TEXT NOT NULL,
                    dni TEXT,
                    organismo TEXT,
                    archivo TEXT,
                    estado TEXT NOT NULL,
                    mensaje TEXT,
                    fecha_creacion DATETIME DEFAULT CURRENT_TIMESTAMP
                )
            """);
        }

        con.commit();
    }
}
