from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.cidfonts import UnicodeCIDFont
from reportlab.pdfgen import canvas
from pathlib import Path
out=Path(__file__).resolve().parents[1]/"core"/"fixtures"/"unicode.pdf"
c=canvas.Canvas(str(out),pagesize=(420,640),invariant=True)
for face,words in [('STSong-Light','中文阅读'),('HeiseiMin-W3','日本語')]:
    pdfmetrics.registerFont(UnicodeCIDFont(face))
    c.setFont(face,22)
    c.drawString(25,500,words)
    c.setFont('Helvetica',14)
    c.drawString(25,400,'Reader reader Café')
    c.showPage()
c.save()
