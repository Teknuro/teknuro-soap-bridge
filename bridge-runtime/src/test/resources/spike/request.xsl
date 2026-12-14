<?xml version="1.0" encoding="UTF-8"?>
<!-- SPIKE FIXTURE (tasks/todo.md T4): normalised request JSON (string param) -> SOAP body payload. -->
<xsl:stylesheet version="3.0"
                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                xmlns:fn="http://www.w3.org/2005/xpath-functions"
                xmlns:e="urn:teknuro:spike"
                exclude-result-prefixes="fn">

    <xsl:output method="xml" omit-xml-declaration="yes"/>
    <xsl:param name="request" as="xs:string" xmlns:xs="http://www.w3.org/2001/XMLSchema" required="yes"/>

    <xsl:template name="xsl:initial-template">
        <xsl:variable name="json" select="json-to-xml($request)"/>
        <e:EchoRequest>
            <message><xsl:value-of select="$json/fn:map/fn:string[@key = 'message']"/></message>
        </e:EchoRequest>
    </xsl:template>
</xsl:stylesheet>
