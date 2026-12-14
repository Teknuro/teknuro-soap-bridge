<?xml version="1.0" encoding="UTF-8"?>
<!-- SYNTHETIC EXAMPLE – not derived from any real system -->
<!-- search-persons: normalised request JSON (body, SPEC §5.1) -> FindPersonsRequest payload. -->
<xsl:stylesheet version="3.0"
                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                xmlns:fn="http://www.w3.org/2005/xpath-functions"
                xmlns:p="urn:teknuro:example:synthetic-person:v1"
                exclude-result-prefixes="xs fn">

    <xsl:output method="xml" omit-xml-declaration="yes"/>
    <xsl:param name="request" as="xs:string" required="yes"/>

    <xsl:template name="xsl:initial-template">
        <xsl:variable name="body" select="json-to-xml($request)/fn:map/fn:map[@key = 'body']"/>
        <p:FindPersonsRequest>
            <p:familyName><xsl:value-of select="$body/fn:string[@key = 'familyName']"/></p:familyName>
            <xsl:if test="$body/fn:string[@key = 'dateOfBirth']">
                <p:dateOfBirth><xsl:value-of select="$body/fn:string[@key = 'dateOfBirth']"/></p:dateOfBirth>
            </xsl:if>
        </p:FindPersonsRequest>
    </xsl:template>
</xsl:stylesheet>
