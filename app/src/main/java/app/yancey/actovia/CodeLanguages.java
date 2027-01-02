package app.yancey.actovia;

import io.noties.prism4j.Prism4j;
import io.noties.prism4j.annotations.PrismBundle;

@PrismBundle(includeAll = true, grammarLocatorClassName = ".CodeGrammars")
final class CodeLanguages {
    static Prism4j create() {
        return new Prism4j(new CodeGrammars());
    }
}
