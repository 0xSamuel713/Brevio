"""Regenerate synthetic integration fixtures only. Requires pypdf."""
from pathlib import Path
from pypdf import PdfWriter
from pypdf.generic import DecodedStreamObject, NameObject
out = Path(__file__).resolve().parents[1] / "core" / "fixtures"
out.mkdir(exist_ok=True)
writer = PdfWriter()
for color in ("1 0 0", "0 0 1"):
    page = writer.add_blank_page(200, 100)
    stream = DecodedStreamObject()
    stream.set_data(f"{color} rg 0 0 100 100 re f".encode())
    page[NameObject("/Contents")] = writer._add_object(stream)
writer.write(out / "colors.pdf")
writer.encrypt("sample-password", algorithm="AES-128")
writer.write(out / "locked.pdf")

from pypdf.annotations import Link
from pypdf.generic import DictionaryObject
book = PdfWriter()
page = book.add_blank_page(300, 200)
book.add_blank_page(300, 200)
font = DictionaryObject({
    NameObject("/Type"): NameObject("/Font"),
    NameObject("/Subtype"): NameObject("/Type1"),
    NameObject("/BaseFont"): NameObject("/Helvetica"),
})
page[NameObject("/Resources")] = DictionaryObject({
    NameObject("/Font"): DictionaryObject({NameObject("/F1"): book._add_object(font)})
})
text = DecodedStreamObject()
text.set_data(b"BT /F1 16 Tf 25 120 Td (Reader reader) Tj ET")
page[NameObject("/Contents")] = book._add_object(text)
book.add_outline_item("Chapter Two", 1)
book.add_annotation(0, Link(rect=(0, 0, 100, 30), target_page_index=1))
book.add_annotation(0, Link(rect=(0, 40, 100, 70), url="https://example.org/"))
book.add_attachment("hello.txt", b"Local PDF")
book.write(out / "navigation.pdf")

long_book = PdfWriter()
for i in range(1001):
    long_book.add_blank_page(200 + i % 2, 100)
long_book.write(out / "long.pdf")

from pypdf.generic import ArrayObject, TextStringObject
layers = PdfWriter()
page = layers.add_blank_page(200,100)
ocg = layers._add_object(DictionaryObject({
    NameObject("/Type"):NameObject("/OCG"), NameObject("/Name"):TextStringObject("Red")
}))
layers.root_object[NameObject("/OCProperties")] = DictionaryObject({
    NameObject("/OCGs"):ArrayObject([ocg]),
    NameObject("/D"):DictionaryObject({
        NameObject("/Order"):ArrayObject([ocg]), NameObject("/ON"):ArrayObject([ocg])
    })
})
page[NameObject("/Resources")] = DictionaryObject({
    NameObject("/Properties"):DictionaryObject({NameObject("/Layer"):ocg})
})
stream = DecodedStreamObject()
stream.set_data(b"/OC /Layer BDC 1 0 0 rg 0 0 200 100 re f EMC")
page[NameObject("/Contents")]=layers._add_object(stream)
layers.write(out / "layers.pdf")

# AcroForm with independent controls for Android platform adapter checks.
from reportlab.pdfgen import canvas
c = canvas.Canvas(str(out/"fields.pdf"), pagesize=(600,800))
f = c.acroForm
f.textfield(name="Name",tooltip="Name",x=20,y=700,value="Sample")
f.textfield(name="Date",tooltip="Date",x=20,y=650,value="")
f.checkbox(name="Accept",tooltip="Accept",x=20,y=600)
for i,v in enumerate(("A","B")):
    f.radio(name="Choice",tooltip="Choice",value=v,selected=i==0,x=20+i*80,y=540)
f.choice(name="City",tooltip="City",options=["Tokyo","London","Paris"],value="Tokyo",x=20,y=460)
c.showPage()
c.save()
