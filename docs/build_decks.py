"""
두 보고 덱(pptx)을 만든다. 저장소 루트에서 `python docs/build_decks.py` 로 부른다.

  docs/01-factcheck-version-optimistic-lock.pptx      — 최초 질문 기준 사실 확인
  docs/02-experiment-results-version-optimistic-lock.pptx — 전체 실험 결과

수치 · 예외 체인은 evidence/lab-refstyle · evidence/lab-classic 의 증거 파일(2026-12-04 실행)에서 옮겼다.
필요 패키지: python-pptx (MIT)
"""
from pathlib import Path
import re

from lxml import etree
from pptx import Presentation
from pptx.chart.data import CategoryChartData
from pptx.dml.color import RGBColor
from pptx.enum.chart import XL_CHART_TYPE, XL_LABEL_POSITION, XL_LEGEND_POSITION
from pptx.enum.shapes import MSO_SHAPE
from pptx.enum.text import MSO_ANCHOR, PP_ALIGN
from pptx.opc.constants import RELATIONSHIP_TYPE as RT
from pptx.oxml.ns import qn
from pptx.util import Inches, Pt

OUT_DIR = Path(__file__).resolve().parent
DATE = "2026-12-04"

FONT = "Malgun Gothic"
CODE_FONT = "Consolas"

TEXT = RGBColor(0x19, 0x19, 0x19)
TEXT_2 = RGBColor(0x66, 0x66, 0x66)
ACCENT = RGBColor(0x25, 0x7D, 0xE0)        # 범주 1(파랑)
SERIES_2 = RGBColor(0xF4, 0x72, 0x30)      # 범주 2(주황)
CRITICAL = RGBColor(0xDC, 0x3C, 0x3D)      # 상태: 판정(✕ 아이콘 + 문구와 함께만 쓴다)
WHITE = RGBColor(0xFF, 0xFF, 0xFF)
TILE = RGBColor(0xF4, 0xF6, 0xF9)
HEAD_FILL = RGBColor(0xEC, 0xF0, 0xF5)
NOTE_FILL = RGBColor(0xFF, 0xF7, 0xE6)
RULE = "D9D9D9"
RULE_STRONG = "8C8C8C"

SLIDE_W = 13.333
SLIDE_H = 7.5
LEFT = 0.6
CONTENT_W = SLIDE_W - 2 * LEFT

TOKEN = re.compile(r"(\*\*.+?\*\*|`.+?`)")


# ---------------------------------------------------------------- 기본 도구

def new_presentation():
    prs = Presentation()
    prs.slide_width = Inches(SLIDE_W)
    prs.slide_height = Inches(SLIDE_H)
    _patch_theme_fonts(prs)
    return prs


def _patch_theme_fonts(prs):
    """테마의 본문 · 제목 글꼴(라틴 · 동아시아)을 맑은 고딕으로 바꾼다. 표 · 차트 글꼴도 따라온다."""
    theme_part = prs.slide_master.part.part_related_by(RT.THEME)
    root = etree.fromstring(theme_part.blob)
    for tag in ("a:majorFont", "a:minorFont"):
        for font in root.iter(qn(tag)):
            font.find(qn("a:latin")).set("typeface", FONT)
            font.find(qn("a:ea")).set("typeface", FONT)
            for script in font.findall(qn("a:font")):
                if script.get("script") == "Hang":
                    script.set("typeface", FONT)
    theme_part._blob = etree.tostring(root, xml_declaration=True, encoding="UTF-8", standalone=True)


def runs_of(text):
    """`**굵게**` 와 `` `코드` `` 만 알아듣는 작은 표기."""
    out = []
    for part in TOKEN.split(text):
        if not part:
            continue
        if part.startswith("**") and part.endswith("**"):
            out.append((part[2:-2], {"bold": True}))
        elif part.startswith("`") and part.endswith("`"):
            out.append((part[1:-1], {"code": True}))
        else:
            out.append((part, {}))
    return out


def style_run(run, size, color, bold=False, code=False):
    font = run.font
    font.size = Pt(size)
    font.bold = bold
    font.color.rgb = color
    rpr = run._r.get_or_add_rPr()
    rpr.set("lang", "ko-KR")
    rpr.set("altLang", "en-US")
    if code:
        font.name = CODE_FONT
        latin = rpr.find(qn("a:latin"))
        ea = rpr.makeelement(qn("a:ea"), {"typeface": FONT})
        latin.addnext(ea)


def set_bullet(paragraph, level=0):
    ppr = paragraph._p.get_or_add_pPr()
    hang = Inches(0.2)
    ppr.set("marL", str(int(Inches(0.2 + 0.25 * level))))
    ppr.set("indent", str(-int(hang)))
    ppr.append(ppr.makeelement(qn("a:buChar"), {"char": "•" if level == 0 else "–"}))


def fill_text(text_frame, paras, size=14, color=TEXT, align=None, space_after=6, line_spacing=1.1):
    """paras: 문자열 또는 {text, size, color, bold, bullet, level, space_after, align} 의 목록."""
    text_frame.word_wrap = True
    first = True
    for spec in paras:
        if isinstance(spec, str):
            spec = {"text": spec}
        paragraph = text_frame.paragraphs[0] if first else text_frame.add_paragraph()
        first = False
        p_size = spec.get("size", size)
        p_color = spec.get("color", color)
        for text, style in runs_of(spec["text"]):
            run = paragraph.add_run()
            run.text = text
            style_run(run, p_size - (0.5 if style.get("code") else 0), p_color,
                      bold=spec.get("bold", False) or style.get("bold", False), code=style.get("code", False))
        paragraph.space_after = Pt(spec.get("space_after", space_after))
        paragraph.line_spacing = line_spacing
        if spec.get("align", align) is not None:
            paragraph.alignment = spec.get("align", align)
        if spec.get("bullet"):
            set_bullet(paragraph, spec.get("level", 0))


def textbox(slide, x, y, w, h, paras, size=14, color=TEXT, align=None, anchor=MSO_ANCHOR.TOP, **kw):
    shape = slide.shapes.add_textbox(Inches(x), Inches(y), Inches(w), Inches(h))
    tf = shape.text_frame
    tf.margin_left = tf.margin_right = Inches(0.02)
    tf.margin_top = tf.margin_bottom = Inches(0.02)
    tf.vertical_anchor = anchor
    fill_text(tf, paras, size=size, color=color, align=align, **kw)
    return shape


def panel(slide, x, y, w, h, fill=TILE, paras=None, size=13, color=TEXT, pad=0.18, anchor=MSO_ANCHOR.TOP, **kw):
    shape = slide.shapes.add_shape(MSO_SHAPE.RECTANGLE, Inches(x), Inches(y), Inches(w), Inches(h))
    shape.fill.solid()
    shape.fill.fore_color.rgb = fill
    shape.line.fill.background()
    shape.shadow.inherit = False
    tf = shape.text_frame
    tf.margin_left = tf.margin_right = Inches(pad)
    tf.margin_top = tf.margin_bottom = Inches(pad * 0.8)
    tf.vertical_anchor = anchor
    if paras:
        fill_text(tf, paras, size=size, color=color, align=PP_ALIGN.LEFT, **kw)
    return shape


def chip(slide, x, y, w, h, text, fill=CRITICAL, size=16):
    shape = slide.shapes.add_shape(MSO_SHAPE.ROUNDED_RECTANGLE, Inches(x), Inches(y), Inches(w), Inches(h))
    shape.adjustments[0] = 0.25
    shape.fill.solid()
    shape.fill.fore_color.rgb = fill
    shape.line.fill.background()
    shape.shadow.inherit = False
    tf = shape.text_frame
    tf.margin_left = tf.margin_right = Inches(0.15)
    tf.vertical_anchor = MSO_ANCHOR.MIDDLE
    fill_text(tf, [{"text": text, "bold": True}], size=size, color=WHITE, align=PP_ALIGN.CENTER, space_after=0)
    return shape


def stat_tile(slide, x, y, w, h, number, label):
    panel(slide, x, y, w, h, paras=[
        {"text": number, "size": 30, "bold": True, "space_after": 2},
        {"text": label, "size": 11.5, "color": TEXT_2, "space_after": 0},
    ], pad=0.2, line_spacing=1.05)


def _border(cell, color, width_pt, sides):
    tcpr = cell._tc.get_or_add_tcPr()
    for tag in ("a:lnB", "a:lnT", "a:lnR", "a:lnL"):
        old = tcpr.find(qn(tag))
        if old is not None:
            tcpr.remove(old)
        line = tcpr.makeelement(qn(tag), {"w": str(int(Pt(width_pt))), "cap": "flat", "cmpd": "sng", "algn": "ctr"})
        if tag[-1] in sides:
            fill = etree.SubElement(line, qn("a:solidFill"))
            etree.SubElement(fill, qn("a:srgbClr"), {"val": color})
            etree.SubElement(line, qn("a:prstDash"), {"val": "solid"})
        else:
            etree.SubElement(line, qn("a:noFill"))
        tcpr.insert(0, line)


def table(slide, x, y, col_w, rows, size=10.5, row_h=0.3, header=True, bold_first_col=False):
    n_rows, n_cols = len(rows), len(col_w)
    frame = slide.shapes.add_table(n_rows, n_cols, Inches(x), Inches(y), Inches(sum(col_w)), Inches(row_h * n_rows))
    tbl_xml = frame._element.graphic.graphicData.tbl
    # 표 스타일을 "스타일 없음"으로 두고 채우기 · 선을 직접 준다.
    tbl_xml.tblPr.find(qn("a:tableStyleId")).text = "{2D5ABB26-0587-4C30-8999-92F81FD0307C}"
    tbl = frame.table
    tbl.first_row = header
    tbl.horz_banding = False
    for j, width in enumerate(col_w):
        tbl.columns[j].width = Inches(width)
    for i in range(n_rows):
        tbl.rows[i].height = Inches(row_h)
        is_head = header and i == 0
        for j in range(n_cols):
            cell = tbl.cell(i, j)
            cell.margin_left = cell.margin_right = Inches(0.07)
            cell.margin_top = cell.margin_bottom = Inches(0.035)
            cell.vertical_anchor = MSO_ANCHOR.MIDDLE
            cell.fill.solid()
            cell.fill.fore_color.rgb = HEAD_FILL if is_head else WHITE
            lines = str(rows[i][j]).split("\n")
            fill_text(cell.text_frame, [{"text": line, "space_after": 0} for line in lines],
                      size=size, color=TEXT, space_after=0, line_spacing=1.0)
            if is_head or (bold_first_col and j == 0):
                for paragraph in cell.text_frame.paragraphs:
                    for run in paragraph.runs:
                        run.font.bold = True
            _border(cell, RULE_STRONG if is_head else RULE, 1.0 if is_head else 0.75, "B")
    return frame


def header(slide, title, kicker=None):
    if kicker:
        textbox(slide, LEFT, 0.28, CONTENT_W, 0.3, [{"text": kicker, "bold": True}], size=12, color=ACCENT, space_after=0)
    textbox(slide, LEFT, 0.62, CONTENT_W, 0.6, [{"text": title, "bold": True}], size=22, space_after=0)


def footer(slide, source, page, total):
    textbox(slide, LEFT, 7.05, CONTENT_W - 1.0, 0.3, [source], size=9, color=TEXT_2, space_after=0)
    textbox(slide, SLIDE_W - LEFT - 0.9, 7.05, 0.9, 0.3, [f"{page} / {total}"], size=9, color=TEXT_2,
            align=PP_ALIGN.RIGHT, space_after=0)


def blank(prs):
    return prs.slides.add_slide(prs.slide_layouts[6])


def title_slide(prs, title, subtitle, note):
    slide = blank(prs)
    band = slide.shapes.add_shape(MSO_SHAPE.RECTANGLE, 0, 0, Inches(0.22), Inches(SLIDE_H))
    band.fill.solid()
    band.fill.fore_color.rgb = ACCENT
    band.line.fill.background()
    textbox(slide, 1.0, 2.2, 11.733, 1.6, [{"text": title, "bold": True}], size=34, line_spacing=1.15)
    textbox(slide, 1.0, 4.0, 11.733, 0.9, [subtitle], size=16, color=TEXT_2)
    textbox(slide, 1.0, 6.25, 11.733, 0.7, [note], size=10.5, color=TEXT_2, space_after=0)
    return slide


def finish(prs, source):
    total = len(prs.slides)
    for index, slide in enumerate(prs.slides, start=1):
        if index > 1:
            footer(slide, source, index, total)


# ---------------------------------------------------------------- 공통 내용

SOURCE = f"출처: evidence/lab-refstyle · evidence/lab-classic 증거 파일 ({DATE} Docker 전체 실행, refstyle 54 · classic 46 = 100 개 테스트 전부 통과)"
ENV_LINE = ("Spring Boot 4.2.0 · Spring Framework 7.1.0 · Spring Data JPA 4.2.0 · Hibernate ORM 7.4.15 · "
            "JDK 25 · PostgreSQL 17.6(READ COMMITTED) · pgjdbc 42.7.14 · JDBC 배치 1000")

CHAIN_ZERO = "`ObjectOptimisticLockingFailureException ← StaleObjectStateException ← StaleStateException`"
CHAIN_NOWAIT = "`CannotAcquireLockException ← LockTimeoutException ← PSQLException`"
CHAIN_SERIAL = "`CannotAcquireLockException ← LockAcquisitionException ← PSQLException`"

# 최종 Docker 전체 실행(evidence/ 에 남긴 실행)의 수치. 증거를 다시 만들면 여기를 고친다.
R1D_FINAL = ("최종 Docker 실행", 92, 98)   # R1-d: (라벨, consumer 소실, batch 소실)
R10B_LOST = 200        # R10-b: @Transactional 만 — 200 회 중 예외 없이 한쪽 변경이 사라진 회차
R10D_BOTH_KEPT = 200   # R10-d: 잠가 읽기(대기) — 200 회 중 두 변경이 모두 남은 회차
R10E_REJECTED = 195     # R10-e: REPEATABLE READ — 200 회 중 한쪽이 40001 로 실패한 회차

# 실행마다 달라지는 값의 관측 범위 (호스트 · Docker 실행을 합친 것)
R1D_BOTH_KEPT = "0~10"       # R1-d: 200 회 중 두 변경이 모두 남은 회차
R1D_LOST = "190~200"        # R1-d: 200 회 중 한쪽 변경이 사라진 회차
R9C_BOTH_KEPT = "185~200"    # R9-c: 200 회 중 두 변경이 모두 남은 회차

# R1-d: 실행별로 200 회 중 사라진 쪽 (앞의 5 번은 앞선 실행에서 기록한 값)
R1D_RUNS = [  # (라벨, consumer 소실, batch 소실)
    ("실행 1 (12:15)", 120, 80),
    ("실행 2 (12:22)", 96, 104),
    ("실행 3 (12:23)", 65, 135),
    ("실행 4 (12:30)", 125, 75),
    ("실행 5 (12:41)", 124, 76),
    R1D_FINAL,
]


# ---------------------------------------------------------------- 덱 1: 사실 확인

def build_factcheck():
    prs = new_presentation()

    title_slide(prs,
                "사실 확인\n“@Version 이 없으면 낙관적 락 예외가 나지 않는다”",
                f"실행 가능한 테스트로 판정한 결과  |  {DATE}",
                ENV_LINE)

    # 2. 판정
    slide = blank(prs)
    header(slide, "판정: 사실이 아니다 — 다만 예외가 나는 조건은 ‘동시 수정’이 아니다", "결론")
    chip(slide, LEFT, 1.45, 4.2, 0.55, "✕  사실 아님 (실험으로 반증)")
    textbox(slide, LEFT + 4.45, 1.5, CONTENT_W - 4.45, 0.5,
            ["@Version 없는 엔티티에서도 `ObjectOptimisticLockingFailureException` 이 실제로 났다."],
            size=13, anchor=MSO_ANCHOR.MIDDLE, space_after=0)
    col_w = (CONTENT_W - 0.5) / 3
    cards = [
        ("예외가 난다", [
            "고치거나 지우려던 행이 그사이 **지워져** UPDATE · DELETE 처리 건수가 0 일 때",
            "Hibernate 는 @Version 과 상관없이 엔티티 행의 처리 건수가 1 이 아니면 예외를 던진다",
            "지워진 **생성형 키** id 로 save(merge) 할 때도 난다",
        ]),
        ("예외가 안 난다", [
            "행이 그대로 있는 상태에서 양쪽이 같은 행을 고칠 때 — **예외 0 건**",
            "뒤에 커밋한 쪽이 전 컬럼을 덮어써 **한쪽 변경이 조용히 사라진다**(lost update)",
            f"반복 실험: 200 회 중 {R1D_LOST} 회 소실. 호출 메서드에 @Transactional 이 있어도 같다",
        ]),
        ("다른 예외로 온다", [
            "잠가 읽기(FOR NO KEY UPDATE NOWAIT) 충돌 → `CannotAcquireLockException` (55P03)",
            "REPEATABLE READ 갱신 충돌 → `CannotAcquireLockException` (40001)",
            "둘 다 낙관적 락 예외가 아니다",
        ]),
    ]
    for k, (title, bullets) in enumerate(cards):
        x = LEFT + k * (col_w + 0.25)
        panel(slide, x, 2.35, col_w, 4.3, paras=[{"text": title, "bold": True, "size": 17, "space_after": 10}]
              + [{"text": b, "bullet": True, "space_after": 8} for b in bullets], size=13.5)

    # 3. 근거
    slide = blank(prs)
    header(slide, "근거: 상황별로 @Version 없는 엔티티에서 실제로 일어난 일", "근거")
    rows = [
        ["상황", "@Version 없을 때 결과", "근거 테스트"],
        ["같은 행을 양쪽이 동시에 수정 (행은 그대로)", "예외 없음 · 나중 커밋이 덮어씀 (lost update)", "R1-a~d, T1-a~c"],
        ["수정 중 다른 쪽이 그 행을 삭제 · 커밋", "커밋에서 **낙관적 락 예외** (UPDATE 0 건)", "R3-a·b, R4-a, T2-a·c"],
        ["같은 행을 양쪽이 겹쳐 삭제", "뒤쪽 커밋에서 **낙관적 락 예외** (DELETE 0 건)", "R3-d(ii), R4-b, T3-a·c"],
        ["지워진 생성형 키 id 로 save (merge)", "SQL 전에 **낙관적 락 예외**", "R6-a, T5-a·b"],
        ["@OptimisticLocking(DIRTY / ALL) 지정", "같은 컬럼(DIRTY) · 모든 컬럼(ALL) 충돌 시 **낙관적 락 예외**", "T7-a·c"],
        ["삭제가 커밋된 뒤 수정 호출", "조회 실패 `ObjectRetrievalFailureException` (낙관적 락 예외 아님)", "R3-c, R8"],
        ["잠가 읽기(NOWAIT) 끼리 충돌", "즉시 `CannotAcquireLockException` · 55P03", "R2-a, R4-c(2)"],
        ["REPEATABLE READ 에서 갱신 충돌", "`CannotAcquireLockException` · 40001", "R7, R10-e, T2-d"],
        ["참조 방식에 @DynamicUpdate 만 추가", "예외 없음 · 겹친 수정은 둘 다 남지만, 모델을 받아 둔 뒤 상대가 먼저 커밋하면 덮어씀", "R9-a·b·c"],
        ["@Transactional 메서드(조회 → 수정)를 동시에 호출", "예외 없음 · 뒤 호출은 UPDATE 에서만 기다렸다 덮어씀 (잠가 읽기·대기를 더하면 둘 다 남음)", "R10-a~e"],
    ]
    table(slide, LEFT, 1.35, [4.0, 5.85, 2.28], rows, size=11.5, row_h=0.43)
    textbox(slide, LEFT, 6.33, CONTENT_W, 0.6,
            ["R = lab-refstyle(참조 도메인 모듈 방식), T = lab-classic(일반 JPA 형태). 낙관적 락 예외의 체인은 모두 "
             + CHAIN_ZERO + " (생성형 키 merge 는 마지막 StaleStateException 없음)"],
            size=11, color=TEXT_2)

    # 4. 왜
    slide = blank(prs)
    header(slide, "왜 그런가: Hibernate 는 엔티티 행의 ‘처리 건수 = 1’ 을 늘 검사한다", "원리")
    panel(slide, LEFT, 1.45, 5.9, 2.35, paras=[
        {"text": "@Version 없음", "bold": True, "size": 15, "space_after": 8},
        {"text": "`update lab_ref.sample_order set … where order_no=?`", "size": 12.5, "space_after": 10},
        {"text": "WHERE 가 키뿐 → 0 건이 되는 경우는 **행이 사라졌을 때뿐**이다. 다른 쪽이 먼저 고쳐도 1 건이므로 그대로 덮어쓴다.",
         "size": 13},
    ])
    panel(slide, LEFT + 6.23, 1.45, 5.9, 2.35, paras=[
        {"text": "@Version 있음 (대조군 T9)", "bold": True, "size": 15, "space_after": 8},
        {"text": "`update … set …, version=? where id=? and version=?`", "size": 12.5, "space_after": 10},
        {"text": "다른 쪽이 먼저 고치면 버전이 달라 0 건 → **동시 수정을 감지**해 lost update 를 막는다(T9-a).",
         "size": 13},
    ])
    textbox(slide, LEFT, 4.1, CONTENT_W, 2.6, [
        {"text": "두 경우 모두 처리 건수가 1 이 아니면 같은 예외를 던진다", "bold": True, "size": 16, "space_after": 10},
        {"text": "예외 체인: " + CHAIN_ZERO, "bullet": True, "size": 13},
        {"text": "메시지 틀도 같다: `… unexpected row count … (expected row count 1 but was 0) [SQL] for entity [… with id '…']` (T9-b)",
         "bullet": True, "size": 13},
        {"text": "그래서 **예외 클래스만으로는 ‘버전 충돌’과 ‘행이 지워짐’을 구분할 수 없다** — 메시지에 실린 SQL 의 WHERE 절만 다르다.",
         "bullet": True, "size": 13},
        {"text": "예외: optional @SecondaryTable 의 보조 행은 0 건이어도 예외 없이 INSERT 로 복구된다 (T8-b).", "size": 11.5, "color": TEXT_2},
    ])

    # 5. 시사점
    slide = blank(prs)
    header(slide, "그래서: 이 예외를 ‘동시 수정 감지’로 읽으면 안 된다", "시사점")
    textbox(slide, LEFT, 1.45, 7.38, 4.9, [
        {"text": "@Version 없는 엔티티의 낙관적 락 예외 = ‘행이 사라졌다’", "bold": True, "size": 16, "space_after": 6},
        {"text": "재시도해도 충돌이 풀리지 않고 조회 실패(`ObjectRetrievalFailureException`)로 바뀔 뿐이다 (R8).",
         "bullet": True, "size": 13, "space_after": 14},
        {"text": "실제 위험은 예외 없는 lost update", "bold": True, "size": 16, "space_after": 6},
        {"text": "컨슈머 · 배치가 같은 행의 다른 컬럼을 고쳐도 한쪽이 사라진다. 호출 메서드에 @Transactional 이 있어도 같다. 로그에도 예외에도 남지 않는다 (R1, R10-a·b, T1).",
         "bullet": True, "size": 13, "space_after": 14},
        {"text": "실측으로 효과가 확인된 수단", "bold": True, "size": 16, "space_after": 6},
        {"text": "@Version — 겹친 동시 수정을 예외로 바꿈 (T9-a)", "bullet": True, "size": 13},
        {"text": "잠가 읽기 — NOWAIT 는 즉시 실패 · 재호출 시 변경 보존(R2-a), 대기는 뒤 호출이 조회에서 기다려 두 변경 보존(R10-c·d). 단 잠그지 않는 쓰기 경로가 있으면 우회된다 (R2-b)",
         "bullet": True, "size": 13},
        {"text": f"@DynamicUpdate — 다른 컬럼 수정을 대부분 보존(R9-c {R9C_BOTH_KEPT}/200)하지만, 모델을 받아 둔 뒤 상대가 먼저 커밋하면 옛 값을 다시 씀 (R9-a)",
         "bullet": True, "size": 13},
    ])
    panel(slide, LEFT + 7.55, 1.45, 4.58, 4.9, fill=NOTE_FILL, pad=0.16, paras=[
        {"text": "확인 필요 (미실험 · 추론)", "bold": True, "size": 14, "space_after": 8},
        {"text": "참조 방식의 update 는 새 트랜잭션에서 엔티티를 다시 읽은 뒤 모델 값을 덮어쓴다. @DynamicUpdate 가 R9-a 에서 막지 못한 것도 이 때문이다.",
         "size": 12.5, "space_after": 8},
        {"text": "같은 이유로 엔티티에 @Version 을 붙여도, 모델을 다른 트랜잭션에서 미리 받아 둔 경우(R1-a · R9-a)에는 방금 다시 읽은 최신 버전으로 비교하므로 lost update 가 막히지 않을 것으로 보인다.",
         "size": 12.5, "space_after": 8},
        {"text": "모델이 읽은 시점의 버전을 들고 다니며 비교하는 처리가 따로 필요할 수 있다 — 후속 실험 권장.", "size": 12.5},
    ])

    # 6. 범위와 출처
    slide = blank(prs)
    header(slide, "실험 범위와 출처", "부록")
    rows = [
        ["항목", "내용"],
        ["질문", "“@Version 필드가 없으면 낙관적 락 예외가 나지 않는다”가 맞는가 — 특히 컨슈머와 배치가 같은 행을 거의 동시에 고칠 때"],
        ["lab-refstyle (R1~R10)", "참조 도메인 모듈 방식: 키 직접 할당 · 연관관계 없음 · MapStruct 매퍼 · 층 서비스 / 도메인 서비스(NOWAIT). R9 대조군(@DynamicUpdate) · R10 앱 서비스(@Transactional) 포함 테스트 54 개 통과"],
        ["lab-classic (T1~T9)", "일반 JPA 형태: 생성형 @Id · orphanRemoval · @SecondaryTable · @DynamicUpdate · @OptimisticLocking · @Version 대조군. 테스트 46 개 통과"],
        ["방법", "이름 붙은 두 트랜잭션을 각자 스레드에서 돌려 순서를 각본으로 정함 · 잠금 대기는 pg_blocking_pids 로 확인 · 예외 체인 전체 클래스를 단언"],
        ["환경", ENV_LINE + " (배치 끔 · 20 으로도 반복)"],
        ["증거", "evidence/lab-refstyle/<테스트 클래스>/<메서드>.log · SUMMARY.md\nevidence/lab-classic/<테스트 클래스>/<메서드>.log · SUMMARY.md"],
    ]
    table(slide, LEFT, 1.45, [2.6, 9.53], rows, size=12, row_h=0.62, bold_first_col=True)

    finish(prs, SOURCE)
    path = OUT_DIR / "01-factcheck-version-optimistic-lock.pptx"
    prs.save(path)
    return path


# ---------------------------------------------------------------- 덱 2: 전체 실험 결과

def r1d_chart(slide, x, y, w, h):
    data = CategoryChartData()
    runs = list(reversed(R1D_RUNS))  # 가로 막대는 아래부터 그리므로 뒤집어 실행 1 이 위에 오게 한다
    data.categories = [label for label, _, _ in runs]
    data.add_series("consumer 의 수령인 변경 소실", [c for _, c, _ in runs])
    data.add_series("batch 의 상태 변경 소실", [b for _, _, b in runs])
    frame = slide.shapes.add_chart(XL_CHART_TYPE.BAR_STACKED, Inches(x), Inches(y), Inches(w), Inches(h), data)
    chart = frame.chart
    chart.font.size = Pt(10.5)
    chart.font.color.rgb = TEXT_2
    chart.has_legend = True
    chart.legend.position = XL_LEGEND_POSITION.TOP
    chart.legend.include_in_layout = False
    chart.legend.font.size = Pt(10.5)
    chart.legend.font.color.rgb = TEXT
    plot = chart.plots[0]
    plot.gap_width = 60
    plot.overlap = 100
    plot.has_data_labels = True
    labels = plot.data_labels
    labels.position = XL_LABEL_POSITION.CENTER
    labels.number_format = "0"
    labels.number_format_is_linked = False
    labels.font.size = Pt(10.5)
    labels.font.bold = True
    labels.font.color.rgb = TEXT
    for series, color in zip(plot.series, (ACCENT, SERIES_2)):
        series.format.fill.solid()
        series.format.fill.fore_color.rgb = color
        series.format.line.color.rgb = WHITE
        series.format.line.width = Pt(1.5)
    value_axis = chart.value_axis
    value_axis.minimum_scale = 0
    value_axis.maximum_scale = 200
    value_axis.major_unit = 50
    value_axis.has_major_gridlines = True
    value_axis.major_gridlines.format.line.color.rgb = RGBColor(0xE6, 0xE6, 0xE6)
    value_axis.format.line.fill.background()
    value_axis.tick_labels.font.size = Pt(10.5)
    category_axis = chart.category_axis
    category_axis.format.line.color.rgb = RGBColor(0xBF, 0xBF, 0xBF)
    category_axis.tick_labels.font.size = Pt(10.5)
    category_axis.tick_labels.font.color.rgb = TEXT
    return frame


def build_results():
    prs = new_presentation()

    title_slide(prs,
                "@Version 없는 엔티티의 동시 수정 실측\n전체 실험 결과",
                f"lab-refstyle (R1~R10) · lab-classic (T1~T9)  |  {DATE}",
                ENV_LINE)

    # 2. 요약
    slide = blank(prs)
    header(slide, "요약: 낙관적 락 예외는 ‘행이 사라졌을 때’ 나고, 동시 수정은 조용히 덮어쓴다", "요약")
    chip(slide, LEFT, 1.45, 5.0, 0.52, "✕  “@Version 없으면 예외 안 남” — 사실 아님", size=15)
    textbox(slide, LEFT, 2.2, 6.6, 4.6, [
        {"text": "낙관적 락 예외는 @Version 없이도 난다. 조건은 UPDATE · DELETE 처리 건수 0 (행이 그사이 지워짐)과 지워진 생성형 키 id 의 merge 다.",
         "bullet": True, "size": 13, "space_after": 9},
        {"text": "행이 남아 있는 동시 수정은 예외 없이 나중 커밋이 전 컬럼을 덮어쓴다. 컨슈머 · 배치처럼 다른 컬럼을 고쳐도 한쪽이 사라진다.",
         "bullet": True, "size": 13, "space_after": 9},
        {"text": "도메인 서비스의 잠가 읽기(NOWAIT)는 즉시 `CannotAcquireLockException`(55P03) 으로 막아 주지만, 층 서비스로 직접 쓰면 우회된다.",
         "bullet": True, "size": 13, "space_after": 9},
        {"text": "@Version 충돌과 ‘행 삭제’는 예외 클래스 · 메시지 틀이 같아 클래스로는 구분할 수 없다 (T9-b).",
         "bullet": True, "size": 13, "space_after": 9},
        {"text": "@DynamicUpdate 를 더하면(R9) 동시 출발 반복에서는 두 변경이 남지만, 모델을 받아 둔 뒤 상대가 먼저 커밋하면 여전히 덮어쓴다.",
         "bullet": True, "size": 13, "space_after": 9},
        {"text": "호출 메서드의 @Transactional 은 호출을 줄 세우지 않는다(R10). 뒤 호출은 UPDATE 에서만 기다렸다 덮어쓴다. 조회에서 기다리게 하려면 잠가 읽기(대기)가 필요하다.",
         "bullet": True, "size": 13, "space_after": 9},
    ])
    tx, tw, th = 7.55, 2.45, 1.95
    stat_tile(slide, tx, 1.45, tw, th, "100 / 100", "테스트 통과\n(refstyle 54 · classic 46)")
    stat_tile(slide, tx + tw + 0.18, 1.45, tw, th, f"{R1D_LOST}", "R1-d: 200 회 반복 동시 수정에서 한쪽 변경이 사라진 회차 (실행마다 다름)")
    stat_tile(slide, tx, 1.45 + th + 0.18, tw, th, "0 건", "행이 남아 있는 동시 수정에서 난 예외")
    stat_tile(slide, tx + tw + 0.18, 1.45 + th + 0.18, tw, th, "5~36 ms", "NOWAIT 잠금 실패까지 걸린 시간 (R2-a, 기다리지 않음)")

    # 3. 질문과 설계
    slide = blank(prs)
    header(slide, "질문과 실험 설계", "설계")
    textbox(slide, LEFT, 1.4, CONTENT_W, 0.75, [
        {"text": "질문: “@Version 필드가 없으면 낙관적 락 예외가 나지 않는다”가 맞는가. 특히 행 하나를 Kafka 컨슈머와 배치 스케줄이 거의 동시에 고치면 어떤 오류가 나는가(또는 안 나는가).",
         "size": 14},
    ])
    half = (CONTENT_W - 0.25) / 2
    panel(slide, LEFT, 2.25, half, 2.55, paras=[
        {"text": "lab-refstyle — R1~R10 (52 시나리오)", "bold": True, "size": 15, "space_after": 6},
        {"text": "키를 호출자가 채움 · 연관관계 없음 · @Version 없음", "bullet": True, "size": 12},
        {"text": "층 서비스 `update` = 조회 → 수정 가능 컬럼 **전부** 덮어쓰기 → 변경 감지", "bullet": True, "size": 12},
        {"text": "도메인 서비스 = `getForUpdate`(NOWAIT) → 층 서비스 update", "bullet": True, "size": 12},
        {"text": "앱 서비스(R10) = @Transactional 메서드에서 조회 → 층 서비스 update", "bullet": True, "size": 12},
    ])
    panel(slide, LEFT + half + 0.25, 2.25, half, 2.55, paras=[
        {"text": "lab-classic — T1~T9 (45 시나리오)", "bold": True, "size": 15, "space_after": 6},
        {"text": "일반 JPA 형태: 생성형 @Id, @OneToMany orphanRemoval, @SecondaryTable", "bullet": True, "size": 12.5},
        {"text": "@DynamicUpdate · @OptimisticLocking(DIRTY/ALL), @Version 대조군(T9)", "bullet": True, "size": 12.5},
        {"text": "삭제된 행 수정(T2)은 JDBC 배치 1000 · 20 · 끔으로 같은 각본을 반복", "bullet": True, "size": 12.5},
    ])
    textbox(slide, LEFT, 4.95, CONTENT_W, 1.95, [
        {"text": "방법", "bold": True, "size": 15, "space_after": 6},
        {"text": "이름 붙은 두 트랜잭션(consumer · batch / tx1 · tx2)을 각자 스레드에서 돌리고, flush · 커밋 순서를 각본이 정한다 (실제 서비스 메서드 호출)",
         "bullet": True, "size": 12.5},
        {"text": "잠금 대기는 sleep 이 아니라 PostgreSQL `pg_blocking_pids` 로 확인한다", "bullet": True, "size": 12.5},
        {"text": "테스트마다 SQL · 바인딩 · 배치 로그 · 예외 체인 전체를 증거 파일로 남기고, 체인 전체 클래스 · 메시지 · SQLState 를 단언한다",
         "bullet": True, "size": 12.5},
        {"text": "JDBC 배치 1000(참조 설정)과 배치 끔(classic 은 20 도)으로 같은 각본을 반복한다", "bullet": True, "size": 12.5},
    ])

    # 4. 예외 체인 범례
    slide = blank(prs)
    header(slide, "예외 체인 읽는 법 — 이 실험에서 관측된 여섯 가지 모양", "범례")
    rows = [
        ["이름", "체인 (바깥 ← 안쪽)", "SQLState", "언제"],
        ["0 건 체인", "ObjectOptimisticLockingFailureException\n← StaleObjectStateException ← StaleStateException", "—",
         "UPDATE · DELETE 처리 건수 0\n(행이 지워짐 / @Version 충돌)"],
        ["merge 체인", "ObjectOptimisticLockingFailureException\n← StaleObjectStateException", "—",
         "생성형 키 detached merge, 행 없음\n(SQL 보내기 전)"],
        ["NOWAIT 체인", "CannotAcquireLockException\n← org.hibernate.exception.LockTimeoutException ← PSQLException", "55P03",
         "잠긴 행을 FOR NO KEY UPDATE NOWAIT"],
        ["직렬화 체인", "CannotAcquireLockException ← LockAcquisitionException\n← (BatchUpdateException ←) PSQLException", "40001",
         "REPEATABLE READ 에서 갱신 충돌"],
        ["유니크 체인", "DataIntegrityViolationException ← ConstraintViolationException\n← (BatchUpdateException ←) PSQLException", "23505",
         "같은 새 키를 동시에 INSERT"],
        ["조회 실패", "ObjectRetrievalFailureException (cause 없음)", "—", "이미 지워진 행을 get"],
    ]
    table(slide, LEFT, 1.4, [1.6, 6.1, 1.1, 3.33], rows, size=11.5, row_h=0.62, bold_first_col=True)
    textbox(slide, LEFT, 6.05, CONTENT_W, 0.9, [
        {"text": "(BatchUpdateException ←) 은 JDBC 배치가 켜져 있을 때만 낀다. 스프링 예외 변환은 커밋(JpaTransactionManager)이나 리포지토리 프록시에서 일어난다 — "
                 "EntityManager.flush 를 직접 부르면 Hibernate · JPA 예외가 그대로 나온다 (T2-b: `OptimisticLockException`, R5-b1: `ConstraintViolationException`).",
         "size": 11, "color": TEXT_2},
    ])

    # 5~6. 결과 지도
    map_rows = [
        ["상황", "결과", "예외", "근거"],
        ["같은 행, 다른 컬럼 동시 수정", "예외 없음 · 한쪽 변경 소실", "—", "R1-a·b·d, T1-a·b"],
        ["같은 행, 같은 컬럼 동시 수정", "예외 없음 · 나중 커밋 값", "—", "R1-c, T1-c"],
        ["@Transactional 메서드(조회 → 수정) 동시 호출", "예외 없음 · 뒤 호출은 UPDATE 에서만 대기 후 덮어씀", "—", "R10-a·b"],
        ["〃 + 잠가 읽기(대기)", "예외 없음 · 뒤 호출이 조회에서 대기 · 두 변경 모두 남음", "—", "R10-c·d"],
        ["〃 @Transactional(REPEATABLE READ)", "조용한 소실 없음 · 겹치면 한쪽 실패", "직렬화 체인", "R10-e"],
        ["잠가 읽기(NOWAIT) 끼리 충돌", "즉시 실패 · 해제 후 재호출 성공, 변경 보존", "NOWAIT 체인", "R2-a, R4-c(2)"],
        ["잠금을 건너뛴 층 서비스 쓰기", "대기 후 성공 · 잠근 쪽 변경 소실", "—", "R2-b"],
        ["REPEATABLE READ 에서 갱신 충돌", "커밋 실패 · 먼저 커밋한 쪽 값 유지", "직렬화 체인", "R7, R10-e, T2-d"],
    ]
    map_rows_2 = [
        ["상황", "결과", "예외", "근거"],
        ["수정 중 다른 쪽이 행 삭제 · 커밋", "커밋에서 실패", "0 건 체인", "R3-a·b, R4-a·c(1)·d(1), R5-c, R6-b, T2, T4-a, T8-c"],
        ["같은 행(자식)을 겹쳐 삭제", "뒤쪽 커밋 실패", "0 건 체인", "R3-d(ii), R4-b, T3-a·c, T4-b·c"],
        ["삭제 커밋 뒤 수정 / 삭제 호출", "수정: 조회 실패 · 삭제: 아무 일 없음", "조회 실패 / —", "R3-c·d(i), R8, T3-b"],
        ["같은 키로 지우고 다시 넣은 뒤 옛 엔티티 수정", "예외 없음 · 새 행을 옛 값으로 덮어씀", "—", "R4-d(2)"],
        ["잠근 행을 다른 쪽이 도메인 삭제", "DELETE 가 대기 후 성공", "—", "R4-c(3)"],
        ["있는 키로 create (merge)", "예외 없음 · SELECT 후 UPDATE 로 덮어씀", "—", "R5-a"],
        ["같은 새 키로 동시 create", "뒤쪽 INSERT 가 대기 후 실패", "유니크 체인", "R5-b"],
        ["지워진 생성형 키 id 로 save", "merge 단계에서 실패 (SQL 전)", "merge 체인", "R6-a, T5-a·b"],
        ["지워진 할당 키로 save", "예외 없음 · 다시 INSERT", "—", "R6-c, T5-c"],
    ]
    map_rows_3 = [
        ["상황", "결과", "예외", "근거"],
        ["@Version (대조군)", "겹친 동시 수정을 뒤쪽 커밋 실패로 바꿈", "0 건 체인", "T9-a·b"],
        ["@OptimisticLocking(DIRTY / ALL)", "DIRTY: 같은 컬럼만 충돌 · ALL: 다른 컬럼도 충돌", "0 건 체인", "T7-a·b·c"],
        ["참조 방식 + @DynamicUpdate (대조군)", "겹친 수정: 둘 다 남음 · 모델을 받아 둔 뒤 상대 커밋: 덮어씀", "—", "R9-a·b·c"],
        ["@SecondaryTable 보조 행만 삭제됨", "예외 없음 · INSERT 로 복구", "—", "T8-b"],
    ]
    map_pages = (("동시 수정", map_rows), ("삭제 · 생성", map_rows_2), ("대조군 · 기타", map_rows_3))
    for page, (topic, rows) in enumerate(map_pages, start=1):
        slide = blank(prs)
        header(slide, f"결과 지도 ({page}/{len(map_pages)}) — {topic}: 상황별로 무슨 일이 났나", "결과 지도")
        table(slide, LEFT, 1.4, [3.6, 3.9, 1.5, 3.13], rows, size=12, row_h=0.52)

    # 7. R1
    slide = blank(prs)
    header(slide, "R1 · 층 서비스 update 끼리 — 예외는 0 건, 변경은 거의 매번 사라진다", "lab-refstyle · R1")
    rows = [
        ["", "각본", "관측 결과"],
        ["R1-a", "각자 get 으로 모델 보관 → consumer update 커밋 → batch update", "예외 없음 · consumer 의 수령인 변경 소실"],
        ["R1-b", "둘 다 바깥 트랜잭션, consumer flush 후 batch 커밋", "batch 대기(확인) 후 성공 · consumer 변경 소실"],
        ["R1-c", "같은 컬럼(수령인)을 겹쳐 수정", "대기 후 성공 · 나중 커밋 값"],
        ["R1-d", "바깥 트랜잭션 없이 동시 출발 200 회 반복", f"예외 0 건 · 200 회 중 {R1D_LOST} 회 한쪽 변경 소실"],
    ]
    table(slide, LEFT, 1.4, [0.7, 3.45, 2.75], rows, size=11.5, row_h=0.62, bold_first_col=True)
    textbox(slide, LEFT, 4.75, 6.9, 2.1, [
        {"text": "batch 의 UPDATE (R1-a)", "bold": True, "size": 12.5, "space_after": 4},
        {"text": "`update lab_ref.sample_order set`", "size": 11, "space_after": 0},
        {"text": "`delivery_memo=?,member_no=?,ordered_at=?,receiver_name=?,status_code=?,`", "size": 11, "space_after": 0},
        {"text": "`total_pay_amount=?,updated_at=?,updated_by=? where order_no=?`", "size": 11, "space_after": 10},
        {"text": "원인: update 가 수정 가능 컬럼을 전부 모델 값으로 덮어쓰고, @Version 이 없어 WHERE 가 키뿐이라 감지할 장치가 없다.",
         "size": 12.5},
    ])
    textbox(slide, 7.85, 1.4, 4.88, 0.35, [
        {"text": "R1-d · 200 회 중 어느 쪽 변경이 사라졌나 (실행별)", "bold": True, "size": 13, "space_after": 0},
    ])
    r1d_chart(slide, 7.75, 1.82, 4.98, 4.03)
    textbox(slide, 7.85, 5.95, 4.88, 0.9, [
        {"text": f"두 변경이 모두 남은 회차는 실행마다 {R1D_BOTH_KEPT} 회뿐이다. 출발 직후 두 get 이 상대 update 의 커밋 전에 끝나 모델 왕복 창이 넓기 때문이다.",
         "size": 11, "color": TEXT_2},
    ])

    # 8. R2
    slide = blank(prs)
    header(slide, "R2 · 도메인 서비스(NOWAIT) — 즉시 실패로 막지만 층 서비스는 우회한다", "lab-refstyle · R2")
    rows = [
        ["", "각본", "관측 결과"],
        ["R2-a", "consumer 가 changeReceiver(잠가 읽기) 후 커밋 전에\nbatch 가 markAsShipped",
         "기다리지 않고 5~36 ms 만에 실패 — NOWAIT 체인 · 55P03\nconsumer 커밋 뒤 재호출은 성공 · consumer 변경 보존(lost update 없음)"],
        ["R2-b", "같은 잠금 상태에서 batch 가 층 서비스\norderService.update",
         "조회는 잠금 없이 통과 · 커밋의 UPDATE 만 대기(확인)\n→ 예외 없이 성공 · consumer 변경 소실"],
    ]
    table(slide, LEFT, 1.4, [0.8, 4.4, 6.93], rows, size=12.5, row_h=0.95, bold_first_col=True)
    textbox(slide, LEFT, 4.5, CONTENT_W, 2.3, [
        {"text": "batch 가 보낸 잠가 읽기 SQL", "bold": True, "size": 13, "space_after": 4},
        {"text": "`select … from lab_ref.sample_order soe1_0 where soe1_0.order_no=? for no key update of soe1_0 nowait`", "size": 11.5,
         "space_after": 8},
        {"text": "체인: " + CHAIN_NOWAIT + " — `PessimisticLockingFailureException` 의 하위 타입이다.", "size": 12.5, "space_after": 12},
        {"text": "도메인 서비스의 잠금은 모든 쓰기 경로가 도메인 서비스를 거칠 때만 효과가 있다.", "bold": True, "size": 14},
    ])

    # 9. R3
    slide = blank(prs)
    header(slide, "R3 · 주문 행 수정과 삭제의 경합 — 여기서 낙관적 락 예외가 난다", "lab-refstyle · R3 (배치 1000 · 끔 모두)")
    rows = [
        ["", "각본", "관측 결과"],
        ["R3-a", "batch 가 조회 · 수정만 해 둔 사이 consumer 가 삭제 · 커밋 → batch 커밋", "0 건 체인 (UPDATE 0 건)"],
        ["R3-b", "consumer 의 DELETE 가 flush 됐지만 커밋 전 → batch 커밋", "batch 대기(확인) → consumer 커밋 뒤 0 건 체인"],
        ["R3-c", "consumer 의 삭제가 커밋된 뒤 batch 가 update 호출", "조회 실패 `ObjectRetrievalFailureException` (UPDATE 안 나감)"],
        ["R3-d(i)", "양쪽이 차례로 delete", "예외 없음 · 뒤쪽은 SELECT 만, DELETE 없음"],
        ["R3-d(ii)", "둘 다 조회까지 끝낸 뒤 차례로 커밋", "뒤쪽 커밋 0 건 체인 (DELETE 0 건)"],
    ]
    table(slide, LEFT, 1.4, [1.1, 5.6, 5.43], rows, size=12, row_h=0.6, bold_first_col=True)
    textbox(slide, LEFT, 5.25, CONTENT_W, 1.6, [
        {"text": "메시지 (배치 1000): `Batch update returned unexpected row count from update 0 (expected row count 1 but was 0) [update lab_ref.sample_order set … where order_no=?] for entity [...SampleOrderEntity with id 'R3A-0001']`",
         "size": 11, "space_after": 6},
        {"text": "메시지 (배치 끔): `Unexpected row count (expected row count 1 but was 0) [...] for entity [...]` — 체인 클래스는 같다.",
         "size": 11, "space_after": 6},
        {"text": "SQLState 없음: SQL 오류가 아니라 Hibernate 의 처리 건수 검사에서 난 예외다.", "size": 11, "color": TEXT_2},
    ])

    # 10. R4
    slide = blank(prs)
    header(slide, "R4 · 자식 행(주문 상품) 경합 — 컨슈머 · 배치 충돌에 가장 가까운 경우", "lab-refstyle · R4 (배치 1000 · 끔 모두)")
    rows = [
        ["", "각본", "관측 결과"],
        ["R4-a", "batch 가 상품 수정 대기 중 consumer 가 상품 일괄 삭제 · 커밋", "0 건 체인 (UPDATE … where line_no=? and order_no=?)"],
        ["R4-b", "양쪽이 일괄 삭제를 SELECT 까지 겹쳐 호출, consumer 먼저 커밋", "뒤쪽 커밋 0 건 체인 (첫 상품 DELETE)"],
        ["R4-c(1)", "consumer 도메인 삭제 flush 후, batch 가 lineService.update", "batch 대기(확인) → 0 건 체인"],
        ["R4-c(2)", "같은 상황에서 batch 가 changeReceiver", "즉시 NOWAIT 체인(55P03) · 커밋 뒤 재호출은 조회 실패"],
        ["R4-c(3)", "batch 가 changeReceiver 로 잠근 동안 consumer 가 도메인 삭제", "consumer 의 DELETE 가 대기 후 예외 없이 삭제"],
        ["R4-d(1)", "consumer 가 상품을 지우고 다른 순번(3·4)으로 다시 넣음", "옛 상품을 고친 batch 커밋 0 건 체인"],
        ["R4-d(2)", "consumer 가 같은 순번(1·2)으로 다시 넣음", "예외 없음 · batch 가 새 행을 덮어씀"],
    ]
    table(slide, LEFT, 1.4, [1.0, 5.6, 5.53], rows, size=11.5, row_h=0.52, bold_first_col=True)
    panel(slide, LEFT, 5.75, CONTENT_W, 1.1, fill=NOTE_FILL, paras=[
        {"text": "R4-d(2) 추가 발견: batch 가 고치지 않은 item_no · item_name(NEW-ITEM-1)까지 옛 값(ITEM-1)으로 되돌렸다. "
                 "UPDATE 가 로딩 당시 값으로 전 컬럼을 보내기 때문이다. consumer 쪽은 같은 키 merge 때 Hibernate 가 대기 중인 DELETE 를 먼저 flush 해 유니크 위반 없이 교체됐다.",
         "size": 12},
    ], pad=0.15)

    # 11. R5
    slide = blank(prs)
    header(slide, "R5 · create(= save = merge) 경합", "lab-refstyle · R5 (배치 1000 · 끔 모두)")
    rows = [
        ["", "각본", "관측 결과"],
        ["R5-a", "이미 있는 키로 create", "예외 없음 · SELECT → UPDATE (INSERT 없음). update 로는 안 바뀌는 member_no · ordered_at 까지 덮어쓰고 모델에 없던 delivery_memo 는 null"],
        ["R5-b1", "같은 새 키로 겹쳐 create · consumer flush → batch flush 대기 확인 → consumer 커밋",
         "batch flush 에서 23505. EntityManager.flush 직접 호출이라 스프링 변환 없음: `ConstraintViolationException ← (BatchUpdateException ←) PSQLException`"],
        ["R5-b2", "같은 각본, batch 를 커밋으로 진행", "유니크 체인 `DataIntegrityViolationException` (DuplicateKeyException 아님) · 23505"],
        ["R5-c", "batch 가 있는 키로 create(UPDATE 예약) 중 consumer 가 삭제 · 커밋", "batch 커밋 0 건 체인 (UPDATE)"],
    ]
    table(slide, LEFT, 1.4, [0.9, 4.4, 6.83], rows, size=12, row_h=0.78, bold_first_col=True)
    textbox(slide, LEFT, 5.6, CONTENT_W, 1.1, [
        {"text": "메시지: `duplicate key value violates unique constraint \"sample_order_pkey\"` · 낙관적 락 예외가 아니다.", "size": 12},
    ])

    # 12. R6~R8
    slide = blank(prs)
    header(slide, "R6 · R7 · R8 — 생성형 키, 격리수준, 재시도", "lab-refstyle · R6~R8 (배치 1000)")
    rows = [
        ["", "각본", "관측 결과"],
        ["R6-a", "지워진 메모(IDENTITY 키)의 id 를 든 모델로 create", "merge 체인 · `Row was already updated or deleted by another transaction for entity [...SampleMemoEntity with id '…']` · INSERT 없음"],
        ["R6-b", "메모 update(get → 덮어쓰기 → save) 중 consumer 가 삭제", "batch 커밋 0 건 체인 (UPDATE lab_ref.sample_memo)"],
        ["R6-c", "대조: 할당 키 주문을 지운 뒤 같은 키로 create", "예외 없음 · SELECT → INSERT 로 다시 생김"],
        ["R7", "batch 가 REPEATABLE READ 로 먼저 읽고, consumer 가 고쳐 커밋 → batch update 커밋",
         "직렬화 체인(배치 1000 이라 BatchUpdateException 포함) · 40001 `could not serialize access due to concurrent update` · consumer 값 유지"],
        ["R8", "R3-a · R4-a 에서 0 건 체인을 받은 뒤 새 트랜잭션에서 같은 호출", "조회 실패 `ObjectRetrievalFailureException` — 재시도로 풀리지 않는다"],
    ]
    table(slide, LEFT, 1.4, [0.8, 4.8, 6.53], rows, size=12, row_h=0.8, bold_first_col=True)

    # 13. R9
    slide = blank(prs)
    header(slide, "R9 · 대조군 @DynamicUpdate — 크게 줄이지만 없애지는 못한다", "lab-refstyle · R9 (배치 1000)")
    rows = [
        ["", "각본", "batch 의 UPDATE", "최종 값"],
        ["R9-a", "R1-a 와 같음: 모델을 받아 둠 → consumer 커밋 → batch update",
         "`set receiver_name=?,status_code=?,`\n`updated_at=?,updated_by=?`", "수령인 = 옛 값 · 상태 = PREPARING\nconsumer 변경 소실"],
        ["R9-b", "R1-b 와 같음: 두 바깥 트랜잭션이 겹침, batch 는 대기(확인) 후 커밋",
         "`set status_code=?,updated_at=?,updated_by=?`", "수령인 = consumer 값 · 상태 = PREPARING\n두 변경 모두 남음"],
        ["R9-c", "R1-d 와 같음: 동시 출발 200 회 반복", "회차마다 다름", f"예외 0 건 · 두 변경 모두 남음 {R9C_BOTH_KEPT}/200\n(실행마다 다름)"],
    ]
    table(slide, LEFT, 1.4, [0.75, 3.85, 4.2, 3.33], rows, size=11.5, row_h=0.8, bold_first_col=True)
    stat_tile(slide, LEFT, 4.85, 3.0, 1.95, f"{R1D_BOTH_KEPT}", "R1-d — 200 회 중 두 변경이 모두 남은 회차\n(전 컬럼 UPDATE)")
    stat_tile(slide, LEFT + 3.2, 4.85, 3.0, 1.95, f"{R9C_BOTH_KEPT}", "R9-c — 200 회 중 두 변경이 모두 남은 회차\n(@DynamicUpdate)")
    textbox(slide, LEFT + 6.5, 4.85, CONTENT_W - 6.5, 1.95, [
        {"text": "왜 갈리나", "bold": True, "size": 13.5, "space_after": 4},
        {"text": "update 트랜잭션 안의 SELECT 가 상대 커밋 **전**이면 모델의 다른 컬럼이 엔티티와 같아 SET 에서 빠진다(R9-b · R9-c).",
         "bullet": True, "size": 12},
        {"text": "상대 커밋 **뒤**면(모델을 받아 두고 시간이 흐른 경우) 옛 값이 ‘바뀐 컬럼’이 되어 다시 쓴다(R9-a). 컨슈머 처리 지연처럼 흔한 상황이다.",
         "bullet": True, "size": 12},
    ])

    # R10
    slide = blank(prs)
    header(slide, "R10 · 호출 메서드에 @Transactional — 뒤 요청은 자동으로 기다리지 않는다", "lab-refstyle · R10 (배치 1000)")
    rows = [
        ["", "앱 서비스 메서드 (조회 → 사본 → 층 서비스 update)", "뒤 호출이 기다리는 곳", "관측 결과"],
        ["R10-a", "@Transactional 만 · consumer 가 UPDATE 를 보내고 커밋 전에 batch 가 호출",
         "조회는 바로 끝남 → UPDATE 에서 대기(확인)", "예외 없음 · batch 가 옛 값으로 덮어써 consumer 변경 소실"],
        ["R10-b", "@Transactional 만 · 동시 출발 200 회 반복", "—", f"예외 0 건 · {R10B_LOST} 회에서 한쪽 변경이 조용히 사라짐"],
        ["R10-c", "@Transactional + 잠가 읽기(FOR NO KEY UPDATE, 대기)",
         "조회에서 대기(확인) · UPDATE 는 아직 안 나감", "예외 없음 · 기다린 뒤 커밋된 값을 읽어 두 변경 모두 남음"],
        ["R10-d", "〃 동시 출발 200 회 반복", "—", f"예외 0 건 · 두 변경 모두 남음 {R10D_BOTH_KEPT}/200"],
        ["R10-e", "@Transactional(isolation = REPEATABLE_READ) · 동시 출발 200 회 반복", "UPDATE 에서 대기 후 실패",
         f"조용한 소실 0 회 · {R10E_REJECTED} 회에서 한쪽이 직렬화 체인(40001)으로 실패"],
    ]
    table(slide, LEFT, 1.35, [0.72, 4.45, 2.86, 4.10], rows, size=11.5, row_h=0.55, bold_first_col=True)
    stat_tile(slide, LEFT, 4.95, 2.6, 1.85, f"{R10B_LOST} / 200", "@Transactional 만 —\n예외 없이 한쪽 변경이 사라진 회차")
    stat_tile(slide, LEFT + 2.78, 4.95, 2.6, 1.85, f"{R10D_BOTH_KEPT} / 200", "잠가 읽기(대기) —\n두 변경이 모두 남은 회차")
    textbox(slide, LEFT + 5.65, 4.95, CONTENT_W - 5.65, 1.9, [
        {"text": "왜 기다리지 않나", "bold": True, "size": 13.5, "space_after": 4},
        {"text": "@Transactional 은 메서드를 한 트랜잭션으로 묶을 뿐 호출을 줄 세우지 않는다. 두 호출이 동시에 읽는다.",
         "bullet": True, "size": 11.5},
        {"text": "기다림은 같은 행에 UPDATE 를 보낼 때만 생긴다. 이미 둘 다 옛 값을 읽은 뒤라 덮어쓴다.",
         "bullet": True, "size": 11.5},
        {"text": "앞 요청을 기다렸다 최신 값으로 처리하려면 조회부터 잠가야 한다(잠가 읽기 · 대기).", "bullet": True, "size": 11.5},
    ])

    # 14~15. lab-classic
    classic_1 = [
        ["", "각본", "관측 결과"],
        ["T1-a·b", "서로 다른 필드를 순차 / 겹쳐 커밋", "예외 없음 · 전 컬럼 UPDATE 로 lost update"],
        ["T1-c", "같은 필드를 양쪽이 수정", "예외 없음 · 나중 커밋 값"],
        ["T1-d", "@DynamicUpdate 로 서로 다른 필드 수정", "변경 컬럼만 SET (`set field_b=? where id=?`) · lost update 사라짐"],
        ["T2-a·c", "삭제 · 커밋된 행을 수정 후 커밋 (배치 1000 · 20 · 끔)", "0 건 체인"],
        ["T2-b", "같은 상황에서 EntityManager.flush", "스프링 변환 없이 `OptimisticLockException ← StaleObjectStateException ← StaleStateException`"],
        ["T2-d", "REPEATABLE READ 스냅샷 뒤 삭제", "직렬화 체인 · 40001"],
        ["T2-e", "repository.flush / saveAndFlush", "리포지토리 프록시가 변환해 0 건 체인"],
        ["T2-f", "Hibernate 통계 optimisticFailureCount", "배치 끔에서만 1 증가, 배치 20 · 1000 에서는 0"],
        ["T3-a·c", "이미 지워진 행을 delete / 겹친 deleteById", "0 건 체인"],
        ["T3-b", "삭제 커밋 뒤 deleteById", "예외 없음 · DELETE 안 나감"],
        ["T4-a~c", "orphanRemoval 자식을 다른 쪽이 수정 · 교체 · 중복 제거", "0 건 체인"],
    ]
    classic_2 = [
        ["", "각본", "관측 결과"],
        ["T5-a·b", "생성형 @Id 를 지운 뒤(또는 없던 id 로) detached save", "merge 체인 (@Version 없이도)"],
        ["T5-c", "대조: 할당 키는 같은 상황에서 save", "예외 없음 · SELECT 후 INSERT"],
        ["T6-a", "PostgreSQL 네이티브 UPDATE 로 같은 값 두 번", "둘 다 1 건 (매치된 행을 센다)"],
        ["T6-b·c", "같은 값 set / 다른 필드만 변경", "변경 감지가 UPDATE 생략 / 전 컬럼 UPDATE 1 건 · 예외 없음"],
        ["T7-a", "@OptimisticLocking(DIRTY) 같은 필드 충돌", "`where id=? and field_a=?` → 0 건 체인"],
        ["T7-b", "DIRTY 서로 다른 필드", "예외 없음 · 둘 다 반영"],
        ["T7-c", "@OptimisticLocking(ALL) 서로 다른 필드", "`where id=? and field_a=? and field_b=?` → 0 건 체인"],
        ["T8-a·b", "@SecondaryTable 보조 행이 없거나 다른 쪽이 지움", "예외 없음 · 보조 행 INSERT (T8-b 는 0 건 UPDATE 가 INSERT 로 복구)"],
        ["T8-c", "대조: 주 테이블 행이 지워진 뒤 수정", "0 건 체인"],
        ["T9-a", "@Version 엔티티로 T1-a 각본", "`where id=? and version=?` → 0 건 체인 · lost update 차단"],
        ["T9-b", "@Version 충돌 vs @Version 없는 삭제 행 수정", "체인 · 메시지 틀이 같고 SQL 의 WHERE 절만 다르다"],
    ]
    for page, rows in enumerate((classic_1, classic_2), start=1):
        slide = blank(prs)
        header(slide, f"lab-classic 결과 ({page}/2) — 일반 JPA 형태에서도 같은 결론",
               "lab-classic · " + ("T1~T4" if page == 1 else "T5~T9"))
        table(slide, LEFT, 1.35, [1.2, 5.0, 5.93], rows, size=11, row_h=0.44, bold_first_col=True)

    # 15. 배치 크기
    slide = blank(prs)
    header(slide, "배치 크기(1000 / 20 / 끔)에 따라 달라진 것과 같은 것", "배치 크기")
    textbox(slide, LEFT, 1.4, CONTENT_W, 5.5, [
        {"text": "같은 것", "bold": True, "size": 16, "space_after": 6},
        {"text": "예외 클래스 체인, 실패 시점, 최종 DB 값 — 어느 쪽이 실패하고 무엇이 남는지는 배치 크기와 무관하다 (R3 · R4 · R5, T2).",
         "bullet": True, "size": 13, "space_after": 16},
        {"text": "달라진 것", "bold": True, "size": 16, "space_after": 6},
        {"text": "메시지 앞부분: 배치 `Batch update returned unexpected row count from update 0 (…)` / 끔 `Unexpected row count (…)`",
         "bullet": True, "size": 13},
        {"text": "여러 건 DELETE (R4-b): 배치는 2 건을 모두 보낸 뒤 실패, 끔은 첫 DELETE 직후 실패해 둘째를 보내지 않는다.",
         "bullet": True, "size": 13},
        {"text": "배치 1000 에서만 0 건 DELETE 실패 직후 같은 키로 SELECT 1 건이 더 나간다 (R3-d(ii), R4-b · 0 건 UPDATE 에는 없음). 원인 확인 필요.",
         "bullet": True, "size": 13},
        {"text": "유니크 · 직렬화 실패 체인에 `java.sql.BatchUpdateException` 이 낀다 (배치일 때만). 메시지도 `could not execute batch [Batch entry 0 …]` vs `could not execute statement`.",
         "bullet": True, "size": 13},
        {"text": "Hibernate 통계 optimisticFailureCount 는 배치(20 · 1000)에서 증가하지 않는다 (T2-f) — 통계로 낙관적 실패를 세는 모니터링은 배치 환경에서 0 으로 보인다.",
         "bullet": True, "size": 13},
    ])

    # 16. 예상과 다른 점
    slide = blank(prs)
    header(slide, "사전 가설과 다르게 나온 것 (lab-refstyle)", "예상과 다름")
    rows = [
        ["항목", "사전 가설", "관측"],
        ["0 건 체인의 모양", "StaleObjectStateException 또는 StaleStateException", "둘 다 체인에 있음. 메시지는 “Row was updated or deleted…”가 아니라 “…unexpected row count… [SQL] for entity […]”"],
        ["R6-a 메시지", "낙관적 락 예외", "예외는 맞음. “Row was already updated or deleted … for entity […]”, StaleStateException 없음(SQL 전 merge 단계)"],
        ["R5-b 유니크 위반", "DataIntegrityViolationException 계열", "DuplicateKeyException 이 아니라 DataIntegrityViolationException 그 자체. flush 직접 호출 경로는 스프링 변환 없음"],
        ["R1-d 소실 빈도", "실행마다 다른 횟수", f"가끔이 아니라 거의 매 회({R1D_LOST}/200). 사라진 쪽은 실행마다 다름"],
        ["R4-d(2) 같은 순번 재삽입", "예외 없이 덮어씀", "덮어씀 + 고치지 않은 item_no · item_name 까지 옛 값으로 되돌림"],
        ["배치 1000 의 0 건 DELETE", "—", "실패 직후 같은 키 SELECT 1 건 추가 (원인 확인 필요)"],
        ["R2-a 의 LockTimeoutException", "LockTimeoutException", "jakarta.persistence 가 아니라 org.hibernate.exception 패키지, 중간 예외 없음"],
    ]
    table(slide, LEFT, 1.4, [2.6, 3.4, 6.13], rows, size=11.5, row_h=0.62, bold_first_col=True)

    # 17. 시사점
    slide = blank(prs)
    header(slide, "시사점 — 무엇으로 막을 수 있나 (실측 근거)", "시사점")
    rows = [
        ["수단", "실측 효과", "한계 · 주의", "근거"],
        ["@Version", "겹친 동시 수정을 0 건 체인으로 바꿔 lost update 차단", "‘행 삭제’와 예외 클래스 · 메시지 틀이 같아 구분 불가", "T9-a·b"],
        ["도메인 서비스 잠가 읽기 (NOWAIT)", "즉시 실패, 해제 뒤 재호출하면 변경 보존", "층 서비스로 직접 쓰면 우회되어 덮어씀", "R2-a·b"],
        ["@Transactional 만 (호출 메서드)", "효과 없음 — 뒤 호출은 UPDATE 에서만 기다렸다 덮어씀", "‘트랜잭션으로 묶었으니 안전하다’는 기대와 다르다", "R10-a·b"],
        ["@Transactional + 잠가 읽기 (대기)", f"뒤 호출이 조회에서 기다려 두 변경 모두 남음 ({R10D_BOTH_KEPT}/200)", "기다리는 동안 커넥션을 쥔다 · 잠그지 않는 쓰기 경로가 있으면 우회된다", "R10-c·d"],
        ["@DynamicUpdate", f"서로 다른 컬럼 수정이 대부분 둘 다 남음 (R9-c {R9C_BOTH_KEPT}/200)", "참조 방식에서 모델을 받아 둔 뒤 상대가 먼저 커밋하면 옛 값을 다시 씀", "T1-d, R9"],
        ["@OptimisticLocking(DIRTY)", "같은 컬럼 충돌만 실패, 다른 컬럼은 둘 다 반영", "@DynamicUpdate 필요", "T7-a·b"],
        ["REPEATABLE READ", "갱신 충돌을 40001 로 차단", "낙관적 락 예외가 아니라 CannotAcquireLockException 으로 온다", "R7, R10-e, T2-d"],
        ["재시도", "—", "@Version 없는 0 건 체인은 ‘행이 사라짐’ → 재시도하면 조회 실패로 바뀔 뿐", "R8"],
    ]
    table(slide, LEFT, 1.32, [2.88, 3.7, 4.55, 1.0], rows, size=11, row_h=0.49, bold_first_col=True)
    panel(slide, LEFT, 5.95, CONTENT_W, 0.85, fill=NOTE_FILL, paras=[
        {"text": "확인 필요 (미실험 · 추론): 참조 방식의 update 는 새 트랜잭션에서 엔티티를 다시 읽고 모델 값을 덮어쓴다(R9-a 가 @DynamicUpdate 로 막지 못한 이유). "
                 "같은 이유로 엔티티에 @Version 만 붙이면, 모델을 미리 받아 둔 경우(R1-a · R9-a)에는 다시 읽은 최신 버전으로 비교하므로 lost update 가 막히지 않을 것으로 보인다. 후속 실험을 권한다.",
         "size": 11},
    ], pad=0.12)

    # 18. 부록
    slide = blank(prs)
    header(slide, "부록 — 테스트 · 증거 위치와 확인 필요 항목", "부록")
    rows = [
        ["항목", "내용"],
        ["테스트 소스", "lab-refstyle/src/test/java/lab/optlock/refstyle/ (R1~R10) · lab-classic/src/test/java/lab/optlock/classic/ (T1~T9)"],
        ["src/main 추가", "lab.optlock.refstyle.variant.dynamicupdate — R9 대조군(@DynamicUpdate 엔티티 · 매퍼 · 리포지토리 · 층 서비스)\nlab.optlock.refstyle.app — R10 앱 서비스(@Transactional 메서드), 층 서비스에 getForUpdate(id, LockWait) 추가. 기존 동작은 그대로"],
        ["증거", "evidence/lab-refstyle/<클래스>/<메서드>.log · SUMMARY.md\nevidence/lab-classic/<클래스>/<메서드>.log · SUMMARY.md"],
        ["마지막 실행", f"{DATE} local/verify-in-docker.sh (JDK 25 컨테이너 + PostgreSQL 17.6 컨테이너)\nlab-refstyle 54 / 54 · lab-classic 46 / 46 통과 (lab-support 도구 자체 검증 3 건 별도)"],
        ["확인 필요", "배치 1000 에서 0 건 DELETE 직후 추가 SELECT 의 원인\n참조 방식(모델 왕복)에서 @Version 의 실제 효과 (미실험)"],
    ]
    table(slide, LEFT, 1.4, [2.8, 9.33], rows, size=12, row_h=0.72, bold_first_col=True)

    finish(prs, SOURCE)
    path = OUT_DIR / "02-experiment-results-version-optimistic-lock.pptx"
    prs.save(path)
    return path


if __name__ == "__main__":
    for built in (build_factcheck(), build_results()):
        print(built)
