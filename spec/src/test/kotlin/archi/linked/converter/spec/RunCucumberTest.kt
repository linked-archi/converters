package archi.linked.converter.spec

import org.junit.platform.suite.api.ConfigurationParameter
import org.junit.platform.suite.api.IncludeEngines
import org.junit.platform.suite.api.SelectClasspathResource
import org.junit.platform.suite.api.Suite

/**
 * Entry point that hands the Gherkin features to the JUnit Platform.
 *
 * Everything about *what* is specified lives in the `.feature` files; this class only says
 * where to find them and where the step definitions are.
 */
@Suite
@IncludeEngines("cucumber")
@SelectClasspathResource("features")
@ConfigurationParameter(key = "cucumber.glue", value = "archi.linked.converter.spec.steps")
@ConfigurationParameter(key = "cucumber.plugin", value = "pretty, summary")
class RunCucumberTest
