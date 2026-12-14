<?xml version="1.0" encoding="UTF-8"?>
<!-- SYNTHETIC EXAMPLE – not derived from any real system -->
<!-- get-person: GetPersonResponse payload (context item) -> OpenAPI 200 JSON (SPEC §5.2). -->
<xsl:stylesheet version="3.0"
                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                xmlns:fn="http://www.w3.org/2005/xpath-functions"
                xmlns:p="urn:teknuro:example:synthetic-person:v1"
                exclude-result-prefixes="fn p">

    <xsl:output method="text"/>

    <xsl:template match="/p:GetPersonResponse">
        <xsl:variable name="person" select="p:person"/>
        <xsl:variable name="json">
            <fn:map>
                <fn:string key="personId"><xsl:value-of select="$person/p:personId"/></fn:string>
                <fn:string key="givenName"><xsl:value-of select="$person/p:givenName"/></fn:string>
                <fn:string key="familyName"><xsl:value-of select="$person/p:familyName"/></fn:string>
                <fn:string key="dateOfBirth"><xsl:value-of select="$person/p:dateOfBirth"/></fn:string>
                <xsl:if test="$person/p:email">
                    <fn:string key="email"><xsl:value-of select="$person/p:email"/></fn:string>
                </xsl:if>
            </fn:map>
        </xsl:variable>
        <xsl:value-of select="xml-to-json($json)"/>
    </xsl:template>
</xsl:stylesheet>
