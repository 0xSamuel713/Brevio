"""Small synthetic boundary PDFs for instrumented tests. Requires pypdf and reportlab."""
from pypdf import PdfReader,PdfWriter
from pypdf.generic import ArrayObject,DictionaryObject,NameObject as N, TextStringObject,DecodedStreamObject
from reportlab.pdfgen import canvas
from pathlib import Path
out=Path(__file__).resolve().parents[1]/"core"/"fixtures"
doc=PdfWriter()
for width,height in [(200,1200),(1200,200),(1,12000),(12000,1)]:
    page=doc.add_blank_page(width,height)
    content=DecodedStreamObject()
    content.set_data(f"1 0 0 rg 0 0 {width} {height} re f 0 0 1 rg 0 0 {width} {height/2} re f".encode())
    page[N('/Contents')]=doc._add_object(content)
doc.write(out/'ratios.pdf')
doc=PdfWriter()
page=doc.add_blank_page(200,100)
def layer(label):
    return doc._add_object(DictionaryObject({N('/Type'):N('/OCG'),N('/Name'):TextStringObject(label)}))
a,b=layer('Red'),layer('Fixed blue')
page[N('/Resources')]=DictionaryObject({N('/Properties'):DictionaryObject({N('/A'):a,N('/B'):b})})
doc.root_object[N('/OCProperties')]=DictionaryObject({N('/OCGs'):ArrayObject([a,b]),N('/D'):DictionaryObject({
    N('/BaseState'):N('/ON'),N('/OFF'):ArrayObject([a]),N('/Locked'):ArrayObject([b])})})
c=DecodedStreamObject()
c.set_data(b"/OC /A BDC 1 0 0 rg 0 0 100 100 re f EMC /OC /B BDC 0 0 1 rg 100 0 100 100 re f EMC")
page[N('/Contents')]=doc._add_object(c)
doc.write(out/'locked-layers.pdf')
c=canvas.Canvas(str(out/'multipage-form.pdf'),pagesize=(400,500),invariant=True)
c.acroForm.textfield(name="First",value="First page",x=20,y=300)
c.acroForm.textfield(name="Fixed",value="Read only",fieldFlags="readOnly",x=20,y=180)
c.showPage()
c.acroForm.textfield(name="Second",value="Second page",maxlen=15,x=20,y=300)
c.showPage()
c.save()
