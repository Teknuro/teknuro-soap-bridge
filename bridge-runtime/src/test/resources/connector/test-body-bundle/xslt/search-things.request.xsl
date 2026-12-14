<?xml version="1.0" encoding="UTF-8"?>
<!-- TEST FIXTURE: proves the body reaches the mapping input as `body`. -->
<xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                xmlns:fn="http://www.w3.org/2005/xpath-functions" xmlns:t="urn:teknuro:test" exclude-result-prefixes="fn">
  <xsl:param name="request"/>
  <xsl:template name="xsl:initial-template">
    <t:SearchThingsRequest><xsl:value-of select="json-to-xml($request)/fn:map/fn:map[@key = 'body']/fn:string[@key = 'name']"/></t:SearchThingsRequest>
  </xsl:template>
</xsl:stylesheet>
