package com.sahayak.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MedWatchLogicTest {
    private val now = MedWatchLogic.parseDate("2026-12-18")
    private val day = 86_400_000L

    private fun item(id: String, title: String, ageDays: Int = 1, source: String = "Lancet", types: List<String> = emptyList(), seen: Boolean = false) =
        MedWatchLogic.make(id, title, "https://x/$id", source, now - ageDays * day, types).copy(seen = seen)

    @Test fun tagsFromTitleAndType() {
        val g = MedWatchLogic.tagsFor("ADA releases new guidelines for diabetes care", "News", emptyList(), false)
        assertTrue(MedWatchLogic.T_GUIDE in g)
        val a = MedWatchLogic.tagsFor("FDA approves new obesity drug", "Reuters", emptyList(), false)
        assertTrue(MedWatchLogic.T_APPROVAL in a)
        val s = MedWatchLogic.tagsFor("Recall (Class I): metformin tablets", "FDA", emptyList(), false)
        assertTrue(MedWatchLogic.T_SAFETY in s)
        val t = MedWatchLogic.tagsFor("Drug X in heart failure", "NEJM", listOf("Randomized Controlled Trial"), false)
        assertTrue(MedWatchLogic.T_TRIAL in t)
        val r = MedWatchLogic.tagsFor("Statins and dementia", "BMJ", listOf("Meta-Analysis", "Systematic Review"), false)
        assertTrue(MedWatchLogic.T_REVIEW in r)
        val o = MedWatchLogic.tagsFor("Nipah outbreak reported in Kerala", "The Hindu", emptyList(), false)
        assertTrue(MedWatchLogic.T_OUTBREAK in o)
        val i = MedWatchLogic.tagsFor("CDSCO approves new TB drug", "PIB", emptyList(), false)
        assertTrue(MedWatchLogic.T_INDIA in i && MedWatchLogic.T_APPROVAL in i)
        val p = MedWatchLogic.tagsFor("Early results on sepsis", "medRxiv", emptyList(), false)
        assertTrue(MedWatchLogic.T_PREPRINT in p)
        assertTrue(MedWatchLogic.T_INDIA in MedWatchLogic.tagsFor("Something", "Google News", emptyList(), true))
        assertTrue(MedWatchLogic.tagsFor("Plain article about diet", "Blog", emptyList(), false).isEmpty())
    }

    @Test fun safetyAlertIsNotOutbreak() {
        val t = MedWatchLogic.tagsFor("FDA safety alert on cough syrup", "FDA", emptyList(), false)
        assertTrue(MedWatchLogic.T_SAFETY in t)
        assertFalse(MedWatchLogic.T_OUTBREAK in t)
    }

    @Test fun scoreOrder() {
        fun sc(title: String, source: String = "x", types: List<String> = emptyList()): Int {
            val tg = MedWatchLogic.tagsFor(title, source, types, false)
            return MedWatchLogic.score(tg, types, title, source)
        }
        val guide = sc("New guideline on hypertension")
        val review = sc("Meta-analysis of statins", types = listOf("Meta-Analysis"))
        val rct = sc("Trial of drug", types = listOf("Randomized Controlled Trial"))
        val plain = sc("Doctors discuss diet")
        val caseRep = sc("A case report of rare lupus", types = listOf("Case Reports"))
        val pre = sc("Randomized trial early result medRxiv", source = "medRxiv")
        assertTrue(guide > review && review > rct && rct > plain && plain > caseRep)
        assertTrue(pre < rct)
        // top journal aur "landmark" upar, "breakthrough" neeche
        assertTrue(sc("Trial of drug", source = "New England Journal of Medicine", types = listOf("Randomized Controlled Trial")) > rct)
        assertTrue(sc("Landmark trial of drug", types = listOf("Randomized Controlled Trial")) > rct)
        assertTrue(sc("Breakthrough trial of drug", types = listOf("Randomized Controlled Trial")) < rct)
        // hamesha 0-100 ke beech
        assertTrue(sc("Landmark guideline", source = "Lancet") <= 100)
        assertTrue(sc("breakthrough preprint", source = "medRxiv") >= 0)
    }

    @Test fun specialtiesAreFoundByWord() {
        assertTrue("Cardiology" in MedWatchLogic.specialtiesFor("New heart failure drug"))
        assertTrue("Diabetes/Endocrine" in MedWatchLogic.specialtiesFor("Semaglutide in obesity"))
        assertTrue("Infectious disease" in MedWatchLogic.specialtiesFor("Dengue cases rising"))
        assertTrue("Critical care" in MedWatchLogic.specialtiesFor("Sepsis bundle in the ICU"))
        // "hiv" kisi shabd ke beech me ho to nahi
        assertFalse("Infectious disease" in MedWatchLogic.specialtiesFor("Archive of old notes"))
        assertEquals(12, MedWatchLogic.SPECIALTIES.size)
    }

    @Test fun duplicateStoriesAreJoined() {
        val a = item("1", "FDA approves new semaglutide pill for obesity treatment", source = "Reuters")
        val b = item("2", "FDA approves semaglutide pill for obesity treatment", source = "Hindu")
        val c = item("3", "Dengue cases rising across Maharashtra this week", source = "TOI")
        val out = MedWatchLogic.dedupe(listOf(a, b, c))
        assertEquals(2, out.size)
        // chhote/alag titles na hatein
        assertEquals(2, MedWatchLogic.dedupe(listOf(item("4", "Statins in elderly adults"), item("5", "Statins in children"))).size)
    }

    @Test fun duplicateKeepsSeenAndJoinsTopics() {
        val seen = item("1", "FDA approves semaglutide pill for obesity treatment", seen = true)
        val dup = item("2", "FDA approves new semaglutide pill for obesity treatment").copy(topics = listOf("semaglutide"))
        val out = MedWatchLogic.dedupe(listOf(dup, seen))
        assertEquals(1, out.size)
        assertEquals("1", out[0].id)
        assertTrue(out[0].seen)
        assertEquals(listOf("semaglutide"), out[0].topics)
    }

    @Test fun mergeKeepsSeenAndDropsOld() {
        val old = listOf(item("a", "Old guideline on asthma care update", ageDays = 3, seen = true), item("b", "Ancient news on malaria drug", ageDays = 60))
        val fresh = listOf(item("a", "Old guideline on asthma care update", ageDays = 3), item("c", "Brand new kidney trial result released", ageDays = 0))
        val m = MedWatchLogic.merge(old, fresh, now)
        assertEquals(setOf("a", "c"), m.map { it.id }.toSet())
        assertTrue(m.first { it.id == "a" }.seen)
        assertFalse(m.first { it.id == "c" }.seen)
        // sabse nayi pehle
        assertEquals("c", m[0].id)
    }

    @Test fun mergeIsCapped() {
        val many = (1..400).map { item("i$it", "alpha$it beta$it gamma$it delta$it epsilon$it", ageDays = 1) }
        assertEquals(MedWatchLogic.KEEP_ITEMS, MedWatchLogic.merge(emptyList(), many, now).size)
    }

    @Test fun feedFiltersAndOrder() {
        val guide = item("g", "New hypertension guideline released today")
        val plain = item("p", "Doctors discuss diet and walking benefits")
        val seenOne = item("s", "Another vitamin D meta-analysis published", types = listOf("Meta-Analysis"), seen = true)
        val mine = item("m", "Tirzepatide weight loss study update").copy(topics = listOf("tirzepatide"))
        val all = listOf(plain, seenOne, guide, mine)
        val ranked = MedWatchLogic.feed(all, now, MedWatchLogic.F_ALL, "")
        assertEquals("g", ranked[0].id)
        assertEquals(setOf("g", "p", "m"), MedWatchLogic.feed(all, now, MedWatchLogic.F_NEW, "").map { it.id }.toSet())
        assertEquals(listOf("m"), MedWatchLogic.feed(all, now, MedWatchLogic.F_MINE, "").map { it.id })
        assertEquals(listOf("g"), MedWatchLogic.feed(all, now, MedWatchLogic.T_GUIDE, "").map { it.id })
        assertEquals(listOf("g"), MedWatchLogic.feed(all, now, MedWatchLogic.F_ALL, "Cardiology").map { it.id })
        assertTrue(MedWatchLogic.feed(all, now, MedWatchLogic.T_OUTBREAK, "").isEmpty())
        // purani khabar (seen/unseen barabar) taaza se neeche
        val older = item("o", "Another hypertension guideline released", ageDays = 20)
        assertTrue(MedWatchLogic.rank(guide, now) > MedWatchLogic.rank(older, now))
    }

    @Test fun agoText() {
        assertEquals("aaj", MedWatchLogic.ago(now - 1000, now))
        assertEquals("kal", MedWatchLogic.ago(now - day - 1000, now))
        assertEquals("5 din pehle", MedWatchLogic.ago(now - 5 * day - 1000, now))
        assertEquals("tareekh pata nahi", MedWatchLogic.ago(0, now))
    }

    @Test fun topicChecks() {
        assertEquals("semaglutide", MedWatchLogic.cleanTopic("  \"semaglutide\" "))
        assertEquals("heart failure", MedWatchLogic.cleanTopic("heart   (failure)"))
        assertTrue(MedWatchLogic.topicProblem("ab", emptyList()).isNotEmpty())
        assertTrue(MedWatchLogic.topicProblem("Dengue", listOf("dengue")).isNotEmpty())
        assertTrue(MedWatchLogic.topicProblem("sepsis", (1..15).map { "t$it$it" }).isNotEmpty())
        assertEquals("", MedWatchLogic.topicProblem("sepsis", listOf("dengue")))
        assertTrue(MedWatchLogic.topicTerm("a \"b\"").contains("\"a b\"[Title/Abstract]"))
    }

    @Test fun urlsAreBuilt() {
        val u = MedWatchLogic.esearchUrl("(a OR b) AND c[pt]", 30, 6)
        assertTrue(u.contains("reldate=30") && u.contains("retmax=6") && u.contains("db=pubmed"))
        assertFalse(u.contains(" "))
        assertEquals("https://eutils.ncbi.nlm.nih.gov/entrez/eutils/esummary.fcgi?db=pubmed&retmode=json&id=1,2", MedWatchLogic.esummaryUrl(listOf("1", "2")))
        val n = MedWatchLogic.newsUrl("FDA approves new drug")
        assertTrue(n.startsWith("https://news.google.com/rss/search?q=") && n.contains("when%3A7d"))
        val r = MedWatchLogic.recallUrl(now)
        assertTrue(r.contains("20261118") && r.contains("20261218"))
        assertFalse(r.contains(" "))
    }

    @Test fun dateParsing() {
        val d = MedWatchLogic.parseDate("Fri, 18 Dec 2026 05:30:00 GMT")
        assertEquals(now + (5 * 60 + 30) * 60_000L, d)
        assertEquals(now + 15 * 3_600_000L + 0, MedWatchLogic.parseDate("2026/12/18 15:00"))
        assertEquals(now, MedWatchLogic.parseDate("20261218"))
        assertEquals(0L, MedWatchLogic.parseDate("kal subah"))
        assertEquals(0L, MedWatchLogic.parseDate(""))
    }

    @Test fun readsGoogleNews() {
        val xml = """<rss><channel>
            <item><title>FDA approves new obesity pill - Reuters</title><link>https://n/1</link><pubDate>Fri, 18 Dec 2026 05:30:00 GMT</pubDate></item>
            <item><title>Short</title><link>https://n/2</link><pubDate>Fri, 18 Dec 2026 05:30:00 GMT</pubDate></item>
            </channel></rss>"""
        val items = MedWatchLogic.fromNews(xml, true, "obesity")
        assertEquals(1, items.size)
        val i = items[0]
        assertEquals("FDA approves new obesity pill", i.title)
        assertEquals("Reuters", i.source)
        assertEquals("gn:https://n/1", i.id)
        assertTrue(MedWatchLogic.T_APPROVAL in i.tags && MedWatchLogic.T_INDIA in i.tags)
        assertEquals(listOf("obesity"), i.topics)
        assertTrue("Diabetes/Endocrine" in i.specialties)
        assertEquals("Title here" to "", MedWatchLogic.splitSource("Title here"))
    }

    @Test fun readsPubmed() {
        val search = """{"header":{},"esearchresult":{"count":"2","idlist":["111","222"]}}"""
        assertEquals(listOf("111", "222"), MedWatchLogic.parseIds(search))
        assertTrue(MedWatchLogic.parseIds("not json").isEmpty())
        assertTrue(MedWatchLogic.parseIds("""{"esearchresult":{}}""").isEmpty())
        val summary = """{"result":{"uids":["111","222"],
            "111":{"uid":"111","title":"Semaglutide and kidney outcomes: a randomized trial.","fulljournalname":"The New England journal of medicine","sortpubdate":"2026/12/15 00:00","pubtype":["Journal Article","Randomized Controlled Trial"]},
            "222":{"uid":"222","title":"","fulljournalname":"X"}}}"""
        val items = MedWatchLogic.fromPubmed(summary, mapOf("111" to listOf("Nephrology")), mapOf("111" to listOf("semaglutide")))
        assertEquals(1, items.size)
        val i = items[0]
        assertEquals("pm:111", i.id)
        assertEquals("Semaglutide and kidney outcomes: a randomized trial", i.title)
        assertEquals("https://pubmed.ncbi.nlm.nih.gov/111/", i.link)
        assertTrue(MedWatchLogic.T_TRIAL in i.tags)
        assertTrue("Nephrology" in i.specialties && "Diabetes/Endocrine" in i.specialties)
        assertEquals(listOf("semaglutide"), i.topics)
        assertEquals(MedWatchLogic.parseDate("20261215"), i.date)
        // New England journal: score ko bonus
        assertTrue(i.score > 70)
        assertTrue(MedWatchLogic.fromPubmed("{}", emptyMap(), emptyMap()).isEmpty())
    }

    @Test fun readsRecalls() {
        val json = """{"results":[
            {"recall_number":"D-1234-2026","product_description":"Metformin 500 mg tablets, 100 count","reason_for_recall":"Contamination with NDMA above limit","classification":"Class I","report_date":"20261210"},
            {"product_description":"No number"}]}"""
        val items = MedWatchLogic.fromRecalls(json)
        assertEquals(1, items.size)
        assertEquals("fda:D-1234-2026", items[0].id)
        assertTrue(MedWatchLogic.T_SAFETY in items[0].tags)
        assertTrue(items[0].title.startsWith("Recall (Class I): Metformin"))
        assertEquals(MedWatchLogic.parseDate("20261210"), items[0].date)
        assertTrue(MedWatchLogic.fromRecalls("""{"error":{"code":"NOT_FOUND"}}""").isEmpty())
    }

    @Test fun savesAndLoadsItems() {
        val a = item("a", "New hypertension guideline released today", seen = true).copy(topics = listOf("bp"))
        val b = item("b", "Dengue cases rising across the state")
        val back = MedWatchLogic.decode(MedWatchLogic.encode(listOf(a, b)))
        assertEquals(listOf(a, b), back)
        assertTrue(MedWatchLogic.decode("bad").isEmpty())
        assertTrue(MedWatchLogic.decode("[{\"id\":\"\"}]").isEmpty())
    }

    @Test fun alertsOnlyImportantNewOnes() {
        val big = item("big", "FDA issues new safety warning for drug Z").copy(score = 90)
        val seen = item("seen", "Old safety news", seen = true).copy(score = 95)
        val low = item("low", "Minor cohort note").copy(score = 40)
        val old = item("old", "Very old warning", ageDays = 10).copy(score = 90)
        val done = item("done", "Already alerted warning").copy(score = 90)
        val list = MedWatchLogic.alertable(listOf(low, seen, big, old, done), setOf("done"), now)
        assertEquals(listOf("big"), list.map { it.id })
    }

    @Test fun alertsAreCapped() {
        val many = (1..6).map { item("m$it", "alpha$it beta$it gamma$it delta$it").copy(score = 90) }
        assertEquals(MedWatchLogic.MAX_ALERTS, MedWatchLogic.alertable(many, emptySet(), now).size)
    }

    @Test fun digestTopFiveRecent() {
        val items = (1..8).map { item("d$it", "alpha$it beta$it gamma$it delta$it").copy(score = 50 + it) } +
            item("older", "Ancient high one", ageDays = 20).copy(score = 100)
        val d = MedWatchLogic.digest(items, now)
        assertEquals(5, d.size)
        assertEquals("d8", d[0].id)
        assertFalse(d.any { it.id == "older" })
        assertTrue(MedWatchLogic.digestText(d).startsWith("1. "))
    }

    @Test fun levelsAndNextDigest() {
        assertEquals("🔴 Bahut zaroori", MedWatchLogic.level(85))
        assertEquals("🟠 Zaroori", MedWatchLogic.level(65))
        assertEquals("", MedWatchLogic.level(30))
        val ist = java.util.TimeZone.getTimeZone("Asia/Kolkata")
        val morning = MedWatchLogic.parseDate("2026-12-18") + 1000L // 05:30 IST
        val at = MedWatchLogic.nextDigestAt(morning, 8, ist)
        assertTrue(at > morning && at - morning < 3 * 3_600_000L)
        val after = MedWatchLogic.nextDigestAt(at + 1000L, 8, ist)
        assertEquals(24 * 3_600_000L, after - at)
    }

    // ---------- Phase 3: depth card aur aankda-match ----------

    private val source = "Title: Drug X in heart failure\nSource: NEJM\nAbstract:\nRandomized trial of 1,200 patients. HR 0.78 (95% CI 0.65-0.93). Follow-up 2.5 years."

    @Test fun numbersAreNormalised() {
        val n = MedWatchLogic.numbersIn("1,200 patients, HR 0.50, 95% CI 0.65-0.93, 2.5 years")
        assertTrue("1200" in n && "0.5" in n && "95" in n && "0.65" in n && "0.93" in n && "2.5" in n)
    }

    @Test fun guardKeepsProvenNumbersAndDropsInvented() {
        val proven = MedWatchLogic.numbersIn(source)
        val (text, cut) = MedWatchLogic.guardText("1200 mareez the. HR 0.78 tha. NNT 25 tha. Dose 40 mg di jaati hai.", proven)
        assertEquals(2, cut)
        assertTrue(text.contains("1200 mareez the."))
        assertTrue(text.contains("HR 0.78 tha."))
        assertFalse(text.contains("NNT 25"))
        assertFalse(text.contains("40 mg"))
        // peeche peeche hate vakya ek hi note banate hain
        assertEquals(1, Regex(Regex.escape(MedWatchLogic.NOT_IN_SOURCE)).findAll(text).count())
    }

    @Test fun smallWholeNumbersNeedNoProof() {
        val (text, cut) = MedWatchLogic.guardText("3 cheezein yaad rakho. 2 goliyan.", MedWatchLogic.numbersIn(source))
        assertEquals(0, cut)
        assertTrue(text.contains("3 cheezein"))
    }

    @Test fun parsesCardAndGuardsEveryField() {
        val raw = "```json\n{\"new\":\"Naya trial aaya.\",\"change\":\"pata nahi\",\"evidence\":\"1200 mareez. HR 0.78. NNT 25.\"," +
            "\"practice\":[\"Dose 100 mg\"],\"india\":\"\",\"exam\":\"HR yaad rakho\"}\n```"
        val card = MedWatchLogic.parseCard(raw, source, "abstract", 5L)!!
        assertEquals("Naya trial aaya.", card.fields["new"])
        assertEquals(MedWatchLogic.UNKNOWN, card.fields["change"])
        assertEquals(MedWatchLogic.UNKNOWN, card.fields["india"])
        assertTrue(card.fields["evidence"]!!.contains("HR 0.78."))
        assertFalse(card.fields["evidence"]!!.contains("NNT 25"))
        assertEquals(MedWatchLogic.NOT_IN_SOURCE, card.fields["practice"])
        assertEquals(2, card.removed)
        assertEquals(MedWatchLogic.CARD_KEYS, card.fields.keys.toList())
    }

    @Test fun badAiAnswerGivesNoCard() {
        assertEquals(null, MedWatchLogic.parseCard("sorry, I cannot", source, "title", 1L))
        assertEquals(null, MedWatchLogic.parseCard("{\"x\":1}", source, "title", 1L))
    }

    @Test fun cardSurvivesSaving() {
        val card = MedWatchLogic.parseCard("{\"new\":\"A\",\"exam\":\"B\"}", source, "title", 9L)!!
        val back = MedWatchLogic.cardFromJson(MedWatchLogic.cardToJson(card))!!
        assertEquals(card.fields, back.fields)
        assertEquals("title", back.basis)
        assertEquals(9L, back.at)
    }

    @Test fun readsAbstractFromPubmedXml() {
        val xml = "<PubmedArticle><Abstract><AbstractText Label=\"BACKGROUND\">Heart &amp; failure.</AbstractText>" +
            "<AbstractText Label=\"RESULTS\">HR was <i>0.78</i>.</AbstractText></Abstract></PubmedArticle>"
        assertEquals("BACKGROUND: Heart & failure.\nRESULTS: HR was 0.78.", MedWatchLogic.abstractFrom(xml))
        assertEquals("", MedWatchLogic.abstractFrom("<PubmedArticle></PubmedArticle>"))
    }

    @Test fun sourceTextHoldsTitleAndAbstract() {
        val i = item("pm:1", "Drug X in heart failure")
        val withAbstract = MedWatchLogic.sourceText(i, "HR 0.78.")
        assertTrue(withAbstract.contains("Title: Drug X in heart failure") && withAbstract.contains("HR 0.78."))
        assertTrue(MedWatchLogic.sourceText(i, "").contains("Only the headline"))
    }

    // ---------- Phase 4: saved aur hafte ke top 5 ----------

    @Test fun savedKeepsNoteAndOrder() {
        val a = item("a", "Semaglutide in heart failure")
        val b = item("b", "Dengue guideline update")
        var list = MedWatchLogic.withSaved(emptyList(), a, "  OPD me dekhna ", 100L)
        list = MedWatchLogic.withSaved(list, b, "", 200L)
        assertEquals(listOf("b", "a"), list.map { it.item.id })
        assertEquals("OPD me dekhna", list[1].note)
        // wahi khabar dobara save: jagah nahi badli, note badla, dohraav nahi
        list = MedWatchLogic.withSaved(list, a, "naya note", 300L)
        assertEquals(2, list.size)
        assertEquals("naya note", list.first { it.item.id == "a" }.note)
        assertEquals(100L, list.first { it.item.id == "a" }.at)
    }

    @Test fun savedSurvivesStorage() {
        val list = MedWatchLogic.withSaved(emptyList(), item("a", "Dengue guideline update"), "yaad", 5L)
        val back = MedWatchLogic.decodeSaved(MedWatchLogic.encodeSaved(list))
        assertEquals(1, back.size)
        assertEquals("Dengue guideline update", back[0].item.title)
        assertEquals("yaad", back[0].note)
        assertEquals(5L, back[0].at)
        assertTrue(MedWatchLogic.decodeSaved("garbage").isEmpty())
    }

    @Test fun savedSearchLooksInNoteTitleAndTags() {
        var list = MedWatchLogic.withSaved(emptyList(), item("a", "Semaglutide in heart failure"), "viva ke liye", 1L)
        list = MedWatchLogic.withSaved(list, item("b", "FDA approves new obesity drug", source = "Reuters"), "", 2L)
        assertEquals(2, MedWatchLogic.searchSaved(list, "").size)
        assertEquals(listOf("a"), MedWatchLogic.searchSaved(list, "VIVA").map { it.item.id })
        assertEquals(listOf("b"), MedWatchLogic.searchSaved(list, "reuters").map { it.item.id })
        assertEquals(listOf("b"), MedWatchLogic.searchSaved(list, "approval").map { it.item.id })
        assertTrue(MedWatchLogic.searchSaved(list, "zzz").isEmpty())
    }

    @Test fun weeklyTakesBestFiveOfLastSevenDays() {
        val items = listOf(
            item("g", "ADA releases new guidelines for diabetes care", ageDays = 2),
            item("m", "Statins and dementia", ageDays = 3, source = "BMJ", types = listOf("Meta-Analysis")),
            item("old", "ESC releases new guidelines for heart failure", ageDays = 20),
            item("x1", "Local clinic opens", ageDays = 1),
            item("x2", "Another local clinic opens", ageDays = 1),
            item("x3", "Third local clinic opens", ageDays = 1),
            item("x4", "Fourth local clinic opens", ageDays = 1)
        )
        val top = MedWatchLogic.weekly(items, now)
        assertEquals(5, top.size)
        assertFalse(top.any { it.id == "old" })
        assertEquals("g", top[0].id)
        assertTrue(MedWatchLogic.weeklyText(top, now).startsWith("🩺 Is hafte ke 5 sabse bade badlav\n1. "))
        assertTrue(MedWatchLogic.weekly(emptyList(), now).isEmpty())
    }

    @Test fun shareTextHasLinkNoteCardAndDisclaimer() {
        val i = item("a", "Drug X in heart failure")
        val card = MedWatchLogic.parseCard("{\"new\":\"Naya trial aaya.\",\"exam\":\"pata nahi\"}", "Title: x", "title", 1L)
        val text = MedWatchLogic.shareText(i, "mera note", card)
        assertTrue(text.contains("https://x/a"))
        assertTrue(text.contains("Mera note: mera note"))
        assertTrue(text.contains("Kya naya hai: Naya trial aaya."))
        assertFalse(text.contains("Exam pointer"))
        assertTrue(text.endsWith(MedWatchLogic.DISCLAIMER))
        assertFalse(MedWatchLogic.shareText(i, "", null).contains("Mera note"))
    }

    // ---------- Phase 5: India aur exam pointers ----------

    @Test fun indiaOfficialItemsGetTagAndBonus() {
        val dcgi = MedWatchLogic.tagsFor("DCGI permits new TB drug", "PIB", emptyList(), false)
        assertTrue(MedWatchLogic.T_INDIA in dcgi)
        val nsq = MedWatchLogic.tagsFor("CDSCO flags 50 drug samples as not of standard quality", "The Hindu", emptyList(), false)
        assertTrue(MedWatchLogic.T_SAFETY in nsq && MedWatchLogic.T_INDIA in nsq)
        val plain = MedWatchLogic.score(listOf(MedWatchLogic.T_APPROVAL), emptyList(), "Regulator approves new TB drug", "Mint")
        val official = MedWatchLogic.score(listOf(MedWatchLogic.T_APPROVAL), emptyList(), "CDSCO approves new TB drug", "Mint")
        assertEquals(plain + 5, official)
    }

    @Test fun indiaQueriesAreMarkedIndia() {
        val india = MedWatchLogic.NEWS_QUERIES.filter { it.india }.map { it.query }
        assertTrue(india.any { it.contains("CDSCO") } && india.any { it.contains("ICMR") } && india.any { it.contains("PIB") })
        assertTrue(india.any { it.contains("not of standard quality") })
        assertTrue(MedWatchLogic.newsUrl(india[0]).startsWith("https://news.google.com/rss/search?q="))
    }

    @Test fun examPointersOnlyWhereCardHasOne() {
        val a = item("a", "Drug X in heart failure")
        val b = item("b", "Dengue guideline update")
        val c = item("c", "Third")
        val saved = MedWatchLogic.withSaved(MedWatchLogic.withSaved(MedWatchLogic.withSaved(emptyList(), a, "", 1L), b, "", 2L), c, "", 3L)
        val withExam = MedWatchLogic.parseCard("{\"exam\":\"HR yaad rakho\"}", "Title: x", "title", 1L)!!
        val noExam = MedWatchLogic.parseCard("{\"new\":\"x\",\"exam\":\"pata nahi\"}", "Title: x", "title", 1L)!!
        val cards = mapOf("a" to withExam, "b" to noExam)
        assertEquals("HR yaad rakho", MedWatchLogic.examOf(withExam))
        assertEquals("", MedWatchLogic.examOf(noExam))
        assertEquals("", MedWatchLogic.examOf(null))
        val list = MedWatchLogic.examList(MedWatchLogic.searchSaved(saved, ""), cards)
        assertEquals("📝 Exam pointers\n1. Drug X in heart failure -> HR yaad rakho", list)
        assertEquals("", MedWatchLogic.examList(saved, emptyMap()))
    }

    // ---------- Favourites (heart) aur chhota summary ----------

    @Test fun heartAddsAndRemoves() {
        val a = item("h1", "New heart failure drug")
        val b = item("h2", "Dengue cases rising in Kerala")
        var list = MedWatchLogic.withFav(emptyList(), a, 10L)
        list = MedWatchLogic.withFav(list, b, 20L)
        assertEquals(listOf("h2", "h1"), MedWatchLogic.favsNewest(list).map { it.item.id })
        assertTrue(MedWatchLogic.isFav(list, "h1"))
        list = MedWatchLogic.withFav(list, a, 30L)
        assertEquals(2, list.size)
        assertEquals(listOf("h1", "h2"), MedWatchLogic.favsNewest(list).map { it.item.id })
        list = MedWatchLogic.withoutFav(list, "h1")
        assertFalse(MedWatchLogic.isFav(list, "h1"))
        assertEquals(1, list.size)
        val back = MedWatchLogic.decodeFavs(MedWatchLogic.encodeFavs(list))
        assertEquals(list.map { it.item.id }, back.map { it.item.id })
        assertEquals(list[0].item.title, back[0].item.title)
        assertEquals(emptyList<MedWatchLogic.Fav>(), MedWatchLogic.decodeFavs("garbage"))
    }

    @Test fun heartIsCapped() {
        var list = emptyList<MedWatchLogic.Fav>()
        for (n in 1..305) list = MedWatchLogic.withFav(list, item("f$n", "Khabar $n"), n.toLong())
        assertEquals(MedWatchLogic.MAX_FAVS, list.size)
        assertEquals("f305", MedWatchLogic.favsNewest(list).first().item.id)
    }

    @Test fun summaryJsonAndNumberGuard() {
        val source = "Title: Statin trial\nAbstract:\nWe randomised 4,120 patients. MACE fell from 12.4% to 9.1%. Limitations: single centre."
        val good = MedWatchLogic.parseShort("""{"summary":"Statin se MACE 9.1% hua. 4,120 mareez the."}""", source)
        assertTrue(good.contains("9.1"))
        val bad = MedWatchLogic.parseShort("""{"summary":"MACE 45% kam hua. Study single centre thi."}""", source)
        assertFalse(bad.contains("45"))
        assertTrue(bad.contains("single centre"))
        assertEquals("", MedWatchLogic.parseShort("""{"summary":""}""", source))
        assertTrue(MedWatchLogic.parseShort("MACE 9.1% hua", source).contains("9.1"))
        assertTrue(MedWatchLogic.parseShort("""{"summary":"${"x".repeat(500)}"}""", source).length <= MedWatchLogic.SHORT_MAX)
    }
}
