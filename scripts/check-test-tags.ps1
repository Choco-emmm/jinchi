<#
.SYNOPSIS
    几秒内检查 UI 测试里引用的字面量 testTag 是否还在生产源码里存在。
.DESCRIPTION
    UI 改版删掉/改名 testTag 后，旧测试往往要等全量 verifyCampus（约 10 分钟）才集中报错。
    本脚本扫描 app/src/test 下常用 tag 匹配函数的字符串字面量参数，与 app/src/main 里能静态
    推断出的 tag 定义比对，列出疑似找不到定义的 tag 并以退出码 1 结束。

    能覆盖的定义形式：
      - testTag("xxx") 等纯字面量；
      - testTag("xxx_${id}") 这类带插值的模板（按通配符匹配，要求有 >=3 字符的固定开头或结尾，
        或 >=6 字符的固定中段）；
      - 通用组件里 "${tagPrefix}_suffix" / "${prefix}_suffix" 这类模板：按同名参数收集实参值
        （具名赋值、参数默认值、变量赋值，以及同类函数调用首个字符串字面量实参；测试代码里传的也算）；
      - 测试代码自己 testTag("xxx") 定义的探针节点；
      - onNodeWithTag("xxx").assertDoesNotExist() / assertCountEquals(0) / fetchSemanticsNodes()...
        isEmpty() 这类反向断言会跳过。

    局限：运行时拼出来的 tag（如 "a" + b）、字符串常量拼接、反射拼装不在覆盖范围内；
    前缀参数只按参数名配对，可能出现同前缀模板误判为“存在”。
.EXAMPLE
    pwsh -File scripts/check-test-tags.ps1
#>
$ErrorActionPreference = "Stop"
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path

if (-not ("JinchiTagCheck" -as [type])) {
    $csharp = @'
using System;
using System.Collections.Generic;
using System.IO;
using System.Text;
using System.Text.RegularExpressions;

public static class JinchiTagCheck
{
    private const char Wild = '\u0001';

    public class TemplateInfo
    {
        public string Text;
        public string LeadingVar;
        public int Position;
    }

    private static readonly Regex TagArgRegex = new Regex(
        "\\b(?:hasTestTag|onNodeWithTag|onAllNodesWithTag|waitForTag|scrollAndClickTag|testTag)\\s*\\(\\s*\"([^\"\\r\\n\\\\$]+)\"",
        RegexOptions.CultureInvariant);
    private static readonly Regex TestDefRegex = new Regex(
        "testTag\\s*\\(\\s*\"([^\"\\r\\n\\\\$]+)\"\\s*\\)",
        RegexOptions.CultureInvariant);
    private static readonly Regex NegAssertRegex = new Regex(
        "\\.assertDoesNotExist\\s*\\(|\\.assertCountEquals\\s*\\(\\s*0\\s*\\)|\\.fetchSemanticsNodes\\s*\\(\\s*\\)[\\s\\S]{0,160}?\\.isEmpty\\s*\\(\\s*\\)",
        RegexOptions.CultureInvariant);
    private static readonly Regex ChainStartRegex = new Regex(
        "\\b(?:hasTestTag|onNodeWithTag|onAllNodesWithTag|waitForTag|scrollAndClickTag)\\b|\\.testTag\\(",
        RegexOptions.CultureInvariant);
    private static readonly Regex InterpolationRegex = new Regex(
        "\\$\\{[^}]*\\}|\\$[A-Za-z_][A-Za-z0-9_]*",
        RegexOptions.CultureInvariant);
    private static readonly Regex EnclosingFunRegex = new Regex(
        "\\bfun\\s+(\\w+)\\s*\\(",
        RegexOptions.CultureInvariant);

    public static string[] Run(string repoRoot, out int checkedCount, out int missingCount)
    {
        string mainDir = Path.Combine(Path.Combine(repoRoot, "app"), Path.Combine("src", "main"), "java");
        string testDir = Path.Combine(Path.Combine(repoRoot, "app"), Path.Combine("src", "test"), "java");
        if (!Directory.Exists(mainDir) || !Directory.Exists(testDir))
            throw new InvalidOperationException("找不到 app/src/main 或 app/src/test：" + repoRoot);

        string[] mainFiles = Directory.GetFiles(mainDir, "*.kt", SearchOption.AllDirectories);
        Array.Sort(mainFiles, StringComparer.Ordinal);
        string[] testFiles = Directory.GetFiles(testDir, "*.kt", SearchOption.AllDirectories);
        Array.Sort(testFiles, StringComparer.Ordinal);
        List<string> mainTexts = new List<string>();
        foreach (string f in mainFiles) mainTexts.Add(File.ReadAllText(f));
        List<string> testTexts = new List<string>();
        foreach (string f in testFiles) testTexts.Add(File.ReadAllText(f));

        HashSet<string> exact = new HashSet<string>(StringComparer.Ordinal);
        List<Regex> anchored = new List<Regex>();
        HashSet<string> anchoredSeen = new HashSet<string>(StringComparer.Ordinal);
        Dictionary<string, List<string>> restsByVar = new Dictionary<string, List<string>>(StringComparer.Ordinal);
        List<KeyValuePair<string, string>> positionalCandidates = new List<KeyValuePair<string, string>>();

        foreach (string text in mainTexts)
        {
            foreach (TemplateInfo info in ExtractTemplates(text))
            {
                if (info.Text.Length == 0) continue;
                if (info.Text.IndexOf(Wild) < 0)
                {
                    if (info.Text.Length >= 3) exact.Add(info.Text);
                    continue;
                }
                if (info.Text[0] != Wild)
                {
                    string anch = BuildRegex(info.Text, 3, 6);
                    if (anch != null && anchoredSeen.Add(anch)) anchored.Add(new Regex(anch, RegexOptions.CultureInvariant));
                    continue;
                }
                if (info.LeadingVar == null) continue;
                if (!Regex.IsMatch(info.LeadingVar, "(?i)(prefix|tag)")) continue;
                string rest = info.Text.Substring(1);
                if (rest.Length == 0) continue;
                List<string> list;
                if (!restsByVar.TryGetValue(info.LeadingVar, out list))
                {
                    list = new List<string>();
                    restsByVar[info.LeadingVar] = list;
                }
                if (!list.Contains(rest)) list.Add(rest);
                MatchCollection fm = EnclosingFunRegex.Matches(text.Substring(0, info.Position));
                if (fm.Count > 0) positionalCandidates.Add(new KeyValuePair<string, string>(fm[fm.Count - 1].Groups[1].Value, info.LeadingVar));
            }
        }

        // 按参数名收集前缀实参值，只在同名参数内部做“前缀 + 模板余部”配对，避免不相干的模板互相放大
        Dictionary<string, List<string>> literalValuesByVar = new Dictionary<string, List<string>>(StringComparer.Ordinal);
        Dictionary<string, List<Regex>> restRegexesByVar = new Dictionary<string, List<Regex>>(StringComparer.Ordinal);
        List<Regex> combinedRegexes = new List<Regex>();
        foreach (KeyValuePair<string, List<string>> kv in restsByVar)
        {
            string varName = kv.Key;
            HashSet<string> values = new HashSet<string>(StringComparer.Ordinal);
            Regex assign = new Regex("\\b" + Regex.Escape(varName) + "\\s*(?::\\s*String\\s*)?=\\s*\"([^\"\\r\\n]*)\"", RegexOptions.CultureInvariant);
            foreach (string text in mainTexts)
            {
                foreach (Match m in assign.Matches(text))
                {
                    string p = InterpolationRegex.Replace(m.Groups[1].Value, Wild.ToString());
                    if (p.Length >= 3) values.Add(p);
                }
            }
            foreach (string text in testTexts)
            {
                foreach (Match m in assign.Matches(text))
                {
                    string p = InterpolationRegex.Replace(m.Groups[1].Value, Wild.ToString());
                    if (p.Length >= 3) values.Add(p);
                }
            }
            HashSet<string> seenFun = new HashSet<string>(StringComparer.Ordinal);
            foreach (KeyValuePair<string, string> cand in positionalCandidates)
            {
                if (cand.Value != varName || !seenFun.Add(cand.Key)) continue;
                Regex call = new Regex("\\b" + Regex.Escape(cand.Key) + "\\s*\\(\\s*\"([^\"\\r\\n$]+)\"", RegexOptions.CultureInvariant);
                foreach (string text in mainTexts)
                {
                    foreach (Match m in call.Matches(text))
                    {
                        if (m.Groups[1].Value.Length >= 3) values.Add(m.Groups[1].Value);
                    }
                }
            }

            List<Regex> restRegexes = new List<Regex>();
            foreach (string rest in kv.Value)
            {
                // 拼接上前缀字面量后头部已足够长，这里对余下部分放宽到 >=1 字符的前缀锚点
                string rx = BuildRegex(rest, 1, 6);
                if (rx != null) restRegexes.Add(new Regex(rx, RegexOptions.CultureInvariant));
            }
            restRegexesByVar[varName] = restRegexes;

            List<string> literalValues = new List<string>();
            foreach (string p in values)
            {
                if (p.IndexOf(Wild) < 0)
                {
                    literalValues.Add(p);
                }
                else
                {
                    foreach (string rest in kv.Value)
                    {
                        string rx = BuildRegex(p + rest, 3, 6);
                        if (rx != null) combinedRegexes.Add(new Regex(rx, RegexOptions.CultureInvariant));
                    }
                }
            }
            literalValuesByVar[varName] = literalValues;
        }

        HashSet<string> testExact = new HashSet<string>(StringComparer.Ordinal);
        List<string> missing = new List<string>();
        checkedCount = 0;

        for (int fi = 0; fi < testFiles.Length; fi++)
        {
            string f = testFiles[fi];
            string rel = f.Substring(repoRoot.Length + 1).Replace('\\', '/');
            string[] lines = File.ReadAllLines(f);
            for (int i = 0; i < lines.Length; i++)
            {
                foreach (Match dm in TestDefRegex.Matches(lines[i])) testExact.Add(dm.Groups[1].Value);
            }
            for (int i = 0; i < lines.Length; i++)
            {
                string line = lines[i];
                foreach (Match m in TagArgRegex.Matches(line))
                {
                    string tag = m.Groups[1].Value;
                    checkedCount++;
                    if (exact.Contains(tag) || testExact.Contains(tag)) continue;
                    if (IsNegativeAssertion(lines, i, m.Index + m.Length)) continue;

                    bool found = false;
                    foreach (Regex r in anchored) { if (r.IsMatch(tag)) { found = true; break; } }
                    if (!found)
                    {
                        foreach (KeyValuePair<string, List<string>> kv in literalValuesByVar)
                        {
                            foreach (string p in kv.Value)
                            {
                                if (tag.Length <= p.Length || !tag.StartsWith(p, StringComparison.Ordinal)) continue;
                                string tail = tag.Substring(p.Length);
                                foreach (Regex r in restRegexesByVar[kv.Key])
                                {
                                    if (r.IsMatch(tail)) { found = true; break; }
                                }
                                if (found) break;
                            }
                            if (found) break;
                        }
                    }
                    if (!found)
                    {
                        foreach (Regex r in combinedRegexes) { if (r.IsMatch(tag)) { found = true; break; } }
                    }
                    if (!found) missing.Add(rel + ":" + (i + 1) + ": " + tag);
                }
            }
        }

        missingCount = missing.Count;
        return missing.ToArray();
    }

    private static bool IsNegativeAssertion(string[] lines, int lineIndex, int tailStart)
    {
        string ctx = lines[lineIndex].Substring(tailStart);
        if (NegAssertRegex.IsMatch(ctx)) return true;
        int limit = Math.Min(lines.Length - 1, lineIndex + 3);
        for (int k = lineIndex + 1; k <= limit; k++)
        {
            string nxt = lines[k];
            ctx = ctx + "\n" + nxt;
            if (NegAssertRegex.IsMatch(ctx)) return true;
            if (ChainStartRegex.IsMatch(nxt)) break;
        }
        return false;
    }

    private static string BuildRegex(string t, int minEdge, int minInterior)
    {
        string[] runs = t.Split(Wild);
        string prefix = runs[0];
        string suffix = runs[runs.Length - 1];
        if (prefix.Length < minEdge && suffix.Length < minEdge)
        {
            string longest = "";
            foreach (string r in runs) if (r.Length > longest.Length) longest = r;
            if (longest.Length < minInterior) return null;
            return ".*" + Regex.Escape(longest) + ".*";
        }
        StringBuilder sb = new StringBuilder("^");
        for (int i = 0; i < runs.Length; i++)
        {
            if (i > 0) sb.Append(".*");
            sb.Append(Regex.Escape(runs[i]));
        }
        sb.Append("$");
        return sb.ToString();
    }

    private static int SkipChar(string t, int i)
    {
        int n = t.Length;
        int j = i + 1;
        while (j < n)
        {
            if (t[j] == '\\') { j += 2; continue; }
            if (t[j] == '\'') return j + 1;
            j++;
        }
        return n;
    }

    private static int SkipTemplateExpr(string t, int j)
    {
        int n = t.Length;
        int depth = 1;
        while (j < n && depth > 0)
        {
            char c = t[j];
            if (c == '"') { j = SkipString(t, j); continue; }
            if (c == '\'') { j = SkipChar(t, j); continue; }
            if (c == '{') { depth++; j++; continue; }
            if (c == '}') { depth--; j++; continue; }
            j++;
        }
        return j;
    }

    private static int SkipString(string t, int i)
    {
        int n = t.Length;
        int j = i + 1;
        while (j < n)
        {
            char ch = t[j];
            if (ch == '\\') { j += 2; continue; }
            if (ch == '"') return j + 1;
            if (ch == '$' && j + 1 < n && t[j + 1] == '{') { j = SkipTemplateExpr(t, j + 2); continue; }
            j++;
        }
        return n;
    }

    private static bool IsIdentStart(char c)
    {
        return c == '_' || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static bool IsIdentPart(char c)
    {
        return IsIdentStart(c) || (c >= '0' && c <= '9');
    }

    // 扫 Kotlin 源码里的字符串字面量，把 ${...} / $ident 替换成 Wild 标记返回模板
    private static List<TemplateInfo> ExtractTemplates(string text)
    {
        List<TemplateInfo> results = new List<TemplateInfo>();
        int n = text.Length;
        int i = 0;
        while (i < n)
        {
            char c = text[i];
            if (c == '/' && i + 1 < n && text[i + 1] == '/')
            {
                while (i < n && text[i] != '\n') i++;
                continue;
            }
            if (c == '/' && i + 1 < n && text[i + 1] == '*')
            {
                int depth = 1;
                i += 2;
                while (i < n && depth > 0)
                {
                    if (i + 1 < n && text[i] == '/' && text[i + 1] == '*') { depth++; i += 2; continue; }
                    if (i + 1 < n && text[i] == '*' && text[i + 1] == '/') { depth--; i += 2; continue; }
                    i++;
                }
                continue;
            }
            if (c == '\'')
            {
                i = SkipChar(text, i);
                continue;
            }
            if (c == '"')
            {
                if (i + 2 < n && text[i + 1] == '"' && text[i + 2] == '"')
                {
                    int end = text.IndexOf("\"\"\"", i + 3, StringComparison.Ordinal);
                    i = end < 0 ? n : end + 3;
                    continue;
                }
                int startPos = i;
                string leadingVar = null;
                StringBuilder sb = new StringBuilder();
                int j = i + 1;
                bool closed = false;
                while (j < n)
                {
                    char ch = text[j];
                    if (ch == '\\')
                    {
                        if (j + 1 < n) { sb.Append(text, j, 2); j += 2; continue; }
                        break;
                    }
                    if (ch == '"') { closed = true; break; }
                    if (ch == '$' && j + 1 < n)
                    {
                        char nx = text[j + 1];
                        if (nx == '{')
                        {
                            int exprStart = j + 2;
                            int exprEnd = SkipTemplateExpr(text, exprStart);
                            if (sb.Length == 0)
                            {
                                string expr = text.Substring(exprStart, Math.Max(0, exprEnd - exprStart - 1));
                                Match im = Regex.Match(expr, "^[A-Za-z_][A-Za-z0-9_]*");
                                if (im.Success) leadingVar = im.Value;
                            }
                            j = exprEnd;
                            sb.Append(Wild);
                            continue;
                        }
                        if (IsIdentStart(nx))
                        {
                            int k = j + 2;
                            while (k < n && IsIdentPart(text[k])) k++;
                            if (sb.Length == 0) leadingVar = text.Substring(j + 1, k - j - 1);
                            j = k;
                            sb.Append(Wild);
                            continue;
                        }
                    }
                    sb.Append(ch);
                    j++;
                }
                if (closed)
                {
                    TemplateInfo info = new TemplateInfo();
                    info.Text = sb.ToString();
                    info.LeadingVar = leadingVar;
                    info.Position = startPos;
                    results.Add(info);
                }
                i = j + 1;
                continue;
            }
            i++;
        }
        return results;
    }
}
'@
    Add-Type -TypeDefinition $csharp
}

$checked = 0
$missing = 0
$violations = [JinchiTagCheck]::Run($repoRoot, [ref]$checked, [ref]$missing)

if ($violations.Count -gt 0) {
    Write-Host "发现 $missing 处测试引用了生产源码里找不到定义的 testTag（共检查 $checked 处）："
    $violations | Sort-Object -Unique | ForEach-Object { Write-Host "  $_" }
    exit 1
}
Write-Host "OK：$checked 处字面量 testTag 都能在生产源码里找到定义。"
exit 0