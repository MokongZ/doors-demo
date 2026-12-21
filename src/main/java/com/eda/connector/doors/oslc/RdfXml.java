package com.eda.connector.doors.oslc;

import com.eda.exception.EdaException;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilderFactory;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** RDF/XML 解析（OSLC 默认表示）：DOM + 命名空间感知，把每个顶层节点转成 {@link OslcResource}。 */
public final class RdfXml {

    private static final String RDF_NS = "http://www.w3.org/1999/02/22-rdf-syntax-ns#";

    private RdfXml() {}

    /** 解析 RDF/XML 文本（已关闭外部实体，防 XXE） */
    public static OslcDocument parse(String requestUri, String xml) {
        Document doc;
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setExpandEntityReferences(false);
            doc = factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
        } catch (Exception e) {
            throw new EdaException("cannot parse RDF/XML from " + requestUri + ": " + e.getMessage(), e);
        }
        Element root = doc.getDocumentElement();
        List<OslcResource> resources = new ArrayList<>();
        for (Element child : childElements(root)) {
            collectResources(child, resources);
        }
        return new OslcDocument(requestUri, resources);
    }

    /**
     * 递归把「带 rdf:about / rdf:nodeID 的节点」收集为资源。
     *
     * <p>OSLC 文档常把 Service/QueryCapability 内联在 ServiceProvider 里，只有把内联节点也暴露出来，
     * {@code byType("ServiceProvider")} 这类查找才能命中；但<b>属性节点</b>（如 {@code <dcterms:title>…}）
     * 不是资源，必须排除，否则会被当成空对象写进快照。
     */
    private static void collectResources(Element el, List<OslcResource> out) {
        boolean isResource =
                !attr(el, RDF_NS, "about").isEmpty() || !attr(el, RDF_NS, "nodeID").isEmpty();
        if (isResource) {
            out.add(toResource(el));
        }
        // 无 rdf:resource 的子元素继续下钻（容器节点本身不是资源）
        for (Element child : childElements(el)) {
            if (attr(child, RDF_NS, "resource").isEmpty()) {
                collectResources(child, out);
            }
        }
    }

    // ------------------------------------------------------------------

    private static OslcResource toResource(Element el) {
        String about = attr(el, RDF_NS, "about");
        if (about.isEmpty()) {
            about = attr(el, RDF_NS, "nodeID");
        }
        Map<String, List<String>> literals = new LinkedHashMap<>();
        Map<String, List<String>> references = new LinkedHashMap<>();
        Map<String, String> propertyUris = new LinkedHashMap<>();

        for (Element child : childElements(el)) {
            collect(child, literals, references, propertyUris);
        }
        return new OslcResource(about, localName(el), literals, references, propertyUris);
    }

    /**
     * 收集一个属性子元素；对<b>内联嵌套资源</b>（如 ServiceProvider → Service → QueryCapability → queryBase）递归深入。
     *
     * <p>OSLC 目录允许把 Service/QueryCapability 内联在同一文档里，递归后父节点即可直接拿到
     * {@code queryBase}，避免为发现流程实现完整的 RDF 图遍历。
     */
    private static void collect(
            Element el,
            Map<String, List<String>> literals,
            Map<String, List<String>> references,
            Map<String, String> propertyUris) {
        String name = localName(el);
        String ref = attr(el, RDF_NS, "resource");
        if (!ref.isEmpty()) {
            references.computeIfAbsent(name, k -> new ArrayList<>()).add(ref);
        } else {
            List<Element> nested = childElements(el);
            if (nested.isEmpty()) {
                String text = el.getTextContent();
                if (text != null && !text.isBlank()) {
                    literals.computeIfAbsent(name, k -> new ArrayList<>()).add(text.trim());
                }
            } else {
                for (Element inner : nested) {
                    collect(inner, literals, references, propertyUris);
                }
            }
        }
        propertyUris.putIfAbsent(name, nullToEmpty(el.getNamespaceURI()) + "|" + name);
    }

    private static List<Element> childElements(Element parent) {
        List<Element> out = new ArrayList<>();
        NodeList nodes = parent.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            Node n = nodes.item(i);
            if (n.getNodeType() == Node.ELEMENT_NODE) {
                out.add((Element) n);
            }
        }
        return out;
    }

    private static String localName(Element el) {
        String ln = el.getLocalName();
        return ln != null ? ln : el.getNodeName();
    }

    /** 取某命名空间下的属性值（对命名空间无感知的解析器回退到带前缀的写法） */
    private static String attr(Element el, String ns, String localName) {
        String v = el.getAttributeNS(ns, localName);
        if (v == null || v.isEmpty()) {
            v = el.getAttribute("rdf:" + localName);
        }
        return v == null ? "" : v.trim();
    }

    /** URI 尾段（http://x/y#Requirement → Requirement；http://x/y/123 → 123） */
    static String tail(String uri) {
        if (uri == null || uri.isEmpty()) {
            return "";
        }
        int cut = Math.max(uri.lastIndexOf('#'), uri.lastIndexOf('/'));
        return cut >= 0 && cut < uri.length() - 1 ? uri.substring(cut + 1) : uri;
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
