<?xml version="1.0" encoding="UTF-8"?>
<!-- SPIKE FIXTURE (tasks/todo.md T4): SOAP body payload (context item) -> response JSON. -->
<xsl:stylesheet version="3.0"
                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                xmlns:fn="http://www.w3.org/2005/xpath-functions"
                xmlns:e="urn:teknuro:spike"
                exclude-result-prefixes="fn e">

    <xsl:output method="text"/>

    <xsl:template match="/e:EchoResponse">
        <xsl:variable name="xml">
            <fn:map>
                <fn:string key="message"><xsl:value-of select="message"/></fn:string>
            </fn:map>
        </xsl:variable>
        <xsl:value-of select="xml-to-json($xml)"/>
    </xsl:template>
</xsl:stylesheet>
