package com.eda.connector.doors.oslc;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** RDF/XML → OslcResource 解析：字面量/引用分层、内联资源展开、分页与类型识别。 */
class RdfXmlTest {

    private static final String NS =
            "xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\" "
                    + "xmlns:dcterms=\"http://purl.org/dc/terms/\" "
                    + "xmlns:oslc=\"http://open-services.net/ns/core#\" "
                    + "xmlns:oslc_rm=\"http://open-services.net/ns/rm#\"";

    @Test
    @DisplayName("查询响应：Requirement 的字面量与链接引用被正确分层")
    void testParse_Requirement_SplitsLiteralsAndReferences() {
        String xml =
                "<rdf:RDF "
                        + NS
                        + ">"
                        + "<oslc:ResponseInfo rdf:about=\"http://doors/qc?page=1\">"
                        + "  <oslc:nextPage rdf:resource=\"http://doors/qc?page=2\"/>"
                        + "</oslc:ResponseInfo>"
                        + "<oslc_rm:Requirement rdf:about=\"http://doors/object/1001\">"
                        + "  <dcterms:identifier>1001</dcterms:identifier>"
                        + "  <dcterms:title>整车速度告警</dcterms:title>"
                        + "  <dcterms:description>车速超过 60km/h 时告警。</dcterms:description>"
                        + "  <oslc_rm:implementedBy rdf:resource=\"http://doors/object/2001\"/>"
                        + "  <rdf:type rdf:resource=\"http://open-services.net/ns/rm#Requirement\"/>"
                        + "</oslc_rm:Requirement>"
                        + "</rdf:RDF>";

        OslcDocument doc = RdfXml.parse("http://doors/qc?page=1", xml);

        // 只有带 rdf:about 的节点才是资源：属性节点（dcterms:identifier 等）不得被当成空对象
        assertThat(doc.resources()).hasSize(2);
        assertThat(doc.allReferences("nextPage")).containsExactly("http://doors/qc?page=2");

        assertThat(doc.byType("Requirement")).hasSize(1);
        OslcResource req = doc.byType("Requirement").get(0);
        assertThat(req.about()).isEqualTo("http://doors/object/1001");
        assertThat(req.literal("identifier")).isEqualTo("1001");
        assertThat(req.literal("title")).isEqualTo("整车速度告警");
        assertThat(req.literal("description")).isEqualTo("车速超过 60km/h 时告警。");
        // 链接落进 references，不混入 literals
        assertThat(req.references("implementedBy")).containsExactly("http://doors/object/2001");
        assertThat(req.literals()).doesNotContainKey("implementedBy");
        // rdf:type 同时提供类型短名别名
        assertThat(req.isType("Requirement")).isTrue();
        assertThat(req.propertyUris()).containsKey("title");
    }

    @Test
    @DisplayName("catalog：内联的 ServiceProvider / QueryCapability 会被展开，queryBase 可直接取到")
    void testParse_InlineCatalog_ExposesServiceProviderAndQueryBase() {
        String xml =
                "<rdf:RDF "
                        + NS
                        + ">"
                        + "<oslc:ServiceProviderCatalog rdf:about=\"http://doors/rm/catalog\">"
                        + "  <oslc:serviceProvider>"
                        + "    <oslc:ServiceProvider rdf:about=\"http://doors/rm/sp/1\">"
                        + "      <dcterms:title>DOORS Project A</dcterms:title>"
                        + "      <oslc:service>"
                        + "        <oslc:Service>"
                        + "          <oslc:domain rdf:resource=\"http://open-services.net/ns/rm#\"/>"
                        + "          <oslc:queryCapability>"
                        + "            <oslc:QueryCapability>"
                        + "              <oslc:queryBase rdf:resource=\"http://doors/rm/qc/objects\"/>"
                        + "            </oslc:QueryCapability>"
                        + "          </oslc:queryCapability>"
                        + "        </oslc:Service>"
                        + "      </oslc:service>"
                        + "    </oslc:ServiceProvider>"
                        + "  </oslc:serviceProvider>"
                        + "</oslc:ServiceProviderCatalog>"
                        + "</rdf:RDF>";

        OslcDocument doc = RdfXml.parse("http://doors/rm/catalog", xml);

        assertThat(doc.byType("ServiceProvider")).hasSize(1);
        OslcResource sp = doc.byType("ServiceProvider").get(0);
        assertThat(sp.literal("title")).isEqualTo("DOORS Project A");
        // 嵌套三层（service → queryCapability → queryBase）被扁平化到 SP 节点
        assertThat(sp.reference("queryBase")).isEqualTo("http://doors/rm/qc/objects");
        assertThat(sp.references("domain")).containsExactly("http://open-services.net/ns/rm#");
    }

    @Test
    @DisplayName("rootservices：取到 serviceProviderCatalog 地址")
    void testParse_RootServices_ReadsCatalogUri() {
        String xml =
                "<rdf:RDF "
                        + NS
                        + ">"
                        + "<oslc:ServiceProviderCatalog rdf:about=\"http://doors/rm/rootservices\">"
                        + "  <oslc_rm:serviceProviderCatalog rdf:resource=\"http://doors/rm/catalog\"/>"
                        + "</oslc:ServiceProviderCatalog>"
                        + "</rdf:RDF>";

        OslcDocument doc = RdfXml.parse("http://doors/rm/rootservices", xml);

        assertThat(doc.allReferences("serviceProviderCatalog")).containsExactly("http://doors/rm/catalog");
    }

    @Test
    @DisplayName("链接文档（只有 rdf:resource，无内联）也能被展开为引用")
    void testParse_ReferenceOnlyDocument() {
        String xml =
                "<rdf:RDF "
                        + NS
                        + ">"
                        + "<oslc:ServiceProvider rdf:about=\"http://doors/rm/sp/1\">"
                        + "  <oslc:service rdf:resource=\"http://doors/rm/service/1\"/>"
                        + "</oslc:ServiceProvider>"
                        + "</rdf:RDF>";

        OslcDocument doc = RdfXml.parse("http://doors/rm/sp/1", xml);

        OslcResource sp = doc.byType("ServiceProvider").get(0);
        assertThat(sp.reference("service")).isEqualTo("http://doors/rm/service/1");
        // 引用节点本身不再作为资源展开
        assertThat(doc.resources()).hasSize(1);
    }
}
