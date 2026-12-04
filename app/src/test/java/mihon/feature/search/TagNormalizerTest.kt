package mihon.feature.search

import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test

class TagNormalizerTest {

    @Test
    fun `normalizes punctuation, counts, and EN-ID-romaji synonyms into canonical IDs`() {
        TagNormalizer.canonicalize("Sci-Fi (1,240)") shouldBe CanonicalTagRef("sci-fi", "Sci-Fi")
        TagNormalizer.canonicalize("Science Fiction") shouldBe CanonicalTagRef("sci-fi", "Sci-Fi")
        TagNormalizer.canonicalize("Fiksi Ilmiah") shouldBe CanonicalTagRef("sci-fi", "Sci-Fi")

        TagNormalizer.canonicalize("Aksi") shouldBe CanonicalTagRef("action", "Action")
        TagNormalizer.canonicalize("Petualangan") shouldBe CanonicalTagRef("adventure", "Adventure")
        TagNormalizer.canonicalize("Kehidupan Sehari-hari") shouldBe CanonicalTagRef("slice-of-life", "Slice of Life")
        TagNormalizer.canonicalize("Shonen") shouldBe CanonicalTagRef("shounen", "Shounen")
        TagNormalizer.canonicalize("Bela Diri") shouldBe CanonicalTagRef("martial-arts", "Martial Arts")
    }

    @Test
    fun `does not over-merge distinct niches`() {
        val isekai = TagNormalizer.canonicalize("Isekai")
        val fantasy = TagNormalizer.canonicalize("Fantasy")
        val murim = TagNormalizer.canonicalize("Murim")
        val martialArts = TagNormalizer.canonicalize("Martial Arts")
        val manhwa = TagNormalizer.canonicalize("Manhwa")
        val manhua = TagNormalizer.canonicalize("Manhua")

        isekai shouldNotBe fantasy
        murim shouldNotBe martialArts
        manhwa shouldNotBe manhua
    }

    @Test
    fun `auto-discovers unknown niche tags cleanly`() {
        val villainess = TagNormalizer.canonicalize("Villainess (42)")
        villainess shouldBe CanonicalTagRef("villainess", "Villainess")

        val regression = TagNormalizer.canonicalize("regression")
        regression shouldBe CanonicalTagRef("regression", "Regression")
    }

    @Test
    fun `formats Library AST genre expression across single and multiple aliases`() {
        TagNormalizer.toLibraryQueryExpression(listOf("Action")) shouldBe "genre:Action"
        TagNormalizer.toLibraryQueryExpression(listOf("Slice of Life")) shouldBe "genre:\"Slice of Life\""
        TagNormalizer.toLibraryQueryExpression(listOf("Sci-Fi", "Science Fiction", "Fiksi Ilmiah")) shouldBe
            "(genre:Sci-Fi OR genre:\"Science Fiction\" OR genre:\"Fiksi Ilmiah\")"
        TagNormalizer.toLibraryQueryExpression(listOf("Harem"), exclude = true) shouldBe "-genre:Harem"
    }
}
