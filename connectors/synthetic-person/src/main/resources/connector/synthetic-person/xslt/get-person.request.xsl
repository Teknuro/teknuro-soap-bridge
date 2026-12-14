<?xml version="1.0" encoding="UTF-8"?>
<!-- SYNTHETIC EXAMPLE – not derived from any real system -->
<!-- get-person: normalised request JSON (string param, SPEC §5.1) -> GetPersonRequest payload. -->
<xsl:stylesheet version="3.0"
                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                xmlns:fn="http://www.w3.org/2005/xpath-functions"
                xmlns:p="urn:teknuro:example:synthetic-person:v1"
                exclude-result-prefixes="xs fn">

    <xsl:output method="xml" omit-xml-declaration="yes"/>
    <xsl:param name="request" as="xs:string" required="yes"/>

    <xsl:template name="xsl:initial-template">
        <xsl:variable name="in" select="json-to-xml($request)"/>
        <p:GetPersonRequest>
            <p:personId><xsl:value-of select="$in/fn:map/fn:map[@key = 'path']/fn:string[@key = 'personId']"/></p:personId>
        </p:GetPersonRequest>
    </xsl:template>
</xsl:stylesheet>
