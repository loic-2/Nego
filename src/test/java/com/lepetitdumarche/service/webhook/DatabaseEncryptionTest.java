package com.lepetitdumarche.service.webhook;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DatabaseEncryptionTest — AC-8 (Story 1.4 AC-6 / NFR-13).
 *
 * Vérifie que le fichier de migration Liquibase 010-pgcrypto-encryption.xml :
 * - Existe et est un XML valide
 * - Active l'extension pgcrypto
 * - Ajoute les colonnes chiffrées sans supprimer les colonnes en clair (H10)
 */
class DatabaseEncryptionTest {

    @Test
    void liquibaseChangelogFile_existsAndIsValidXml() throws Exception {
        // Arrange
        try (InputStream is = getClass().getClassLoader()
                .getResourceAsStream("db/changelog/010-pgcrypto-encryption.xml")) {
            assertThat(is)
                    .as("010-pgcrypto-encryption.xml doit exister dans db/changelog/")
                    .isNotNull();

            // Act — parse XML
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            DocumentBuilder builder = factory.newDocumentBuilder();
            Document document = builder.parse(is);

            // Assert — valid XML avec racine databaseChangeLog
            assertThat(document.getDocumentElement().getTagName())
                    .isEqualTo("databaseChangeLog");
        }
    }

    @Test
    void changeset_enablesPgcryptoExtension() throws Exception {
        // Arrange
        try (InputStream is = getClass().getClassLoader()
                .getResourceAsStream("db/changelog/010-pgcrypto-encryption.xml")) {
            DocumentBuilder builder = DocumentBuilderFactory.newInstance().newDocumentBuilder();
            Document document = builder.parse(is);

            // Act
            NodeList sqlNodes = document.getElementsByTagName("sql");

            // Assert — au moins un changeset SQL avec pgcrypto
            boolean hasPgcrypto = false;
            for (int i = 0; i < sqlNodes.getLength(); i++) {
                String sql = sqlNodes.item(i).getTextContent();
                if (sql != null && sql.contains("CREATE EXTENSION IF NOT EXISTS pgcrypto")) {
                    hasPgcrypto = true;
                    break;
                }
            }
            assertThat(hasPgcrypto)
                    .as("Le changelog doit activer l'extension pgcrypto")
                    .isTrue();
        }
    }

    @Test
    void changeset_addsPhoneNumberEncryptedColumn() throws Exception {
        // Arrange
        try (InputStream is = getClass().getClassLoader()
                .getResourceAsStream("db/changelog/010-pgcrypto-encryption.xml")) {
            DocumentBuilder builder = DocumentBuilderFactory.newInstance().newDocumentBuilder();
            Document document = builder.parse(is);

            // Act
            NodeList columnNodes = document.getElementsByTagName("column");
            boolean hasPhoneEncrypted = false;
            boolean hasBusinessNameEncrypted = false;

            for (int i = 0; i < columnNodes.getLength(); i++) {
                String name = columnNodes.item(i).getAttributes().getNamedItem("name").getNodeValue();
                String type = columnNodes.item(i).getAttributes().getNamedItem("type").getNodeValue();

                if ("phone_number_encrypted".equals(name) && "BYTEA".equals(type)) {
                    hasPhoneEncrypted = true;
                }
                if ("business_name_encrypted".equals(name) && "BYTEA".equals(type)) {
                    hasBusinessNameEncrypted = true;
                }
            }

            // Assert
            assertThat(hasPhoneEncrypted)
                    .as("La colonne phone_number_encrypted BYTEA doit exister sur vendor_phone_numbers")
                    .isTrue();
            assertThat(hasBusinessNameEncrypted)
                    .as("La colonne business_name_encrypted BYTEA doit exister sur vendors")
                    .isTrue();
        }
    }

    @Test
    void changeset_doesNotDropClearTextColumns() throws Exception {
        // Arrange
        try (InputStream is = getClass().getClassLoader()
                .getResourceAsStream("db/changelog/010-pgcrypto-encryption.xml")) {
            DocumentBuilder builder = DocumentBuilderFactory.newInstance().newDocumentBuilder();
            Document document = builder.parse(is);

            // Act — vérifier qu'aucune instruction DROP COLUMN ou DROP TABLE n'existe
            NodeList sqlNodes = document.getElementsByTagName("sql");
            NodeList dropColumnNodes = document.getElementsByTagName("dropColumn");

            // Assert — expand-contract (H10) : on NE supprime PAS les colonnes en clair
            assertThat(dropColumnNodes.getLength())
                    .as("H10 (expand-contract) : aucune colonne ne doit être supprimée")
                    .isZero();

            for (int i = 0; i < sqlNodes.getLength(); i++) {
                String sql = sqlNodes.item(i).getTextContent();
                if (sql != null) {
                    assertThat(sql.toUpperCase())
                            .as("H10 : aucun DROP COLUMN dans les SQL inline")
                            .doesNotContain("DROP COLUMN")
                            .doesNotContain("DROP TABLE");
                }
            }
        }
    }

    @Test
    void changelogIsReferencedInMasterXml() throws Exception {
        // Arrange
        try (InputStream is = getClass().getClassLoader()
                .getResourceAsStream("db/changelog/db-changelog-master.xml")) {
            assertThat(is)
                    .as("db-changelog-master.xml doit exister")
                    .isNotNull();

            DocumentBuilder builder = DocumentBuilderFactory.newInstance().newDocumentBuilder();
            Document document = builder.parse(is);

            // Act
            NodeList includeNodes = document.getElementsByTagName("include");

            // Assert
            boolean has010Include = false;
            for (int i = 0; i < includeNodes.getLength(); i++) {
                String file = includeNodes.item(i).getAttributes().getNamedItem("file").getNodeValue();
                if (file != null && file.contains("010-pgcrypto-encryption.xml")) {
                    has010Include = true;
                    break;
                }
            }
            assertThat(has010Include)
                    .as("010-pgcrypto-encryption.xml doit être inclus dans db-changelog-master.xml")
                    .isTrue();
        }
    }
}
