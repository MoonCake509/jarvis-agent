from conftest import API
from jarvis_server.documents import render_pdf, find_pdf_font


def test_create_txt_document(client, auth):
    r = client.post(API + "/documents", json={"title": "Заметка", "text": "Привет, мир", "format": "txt"}, headers=auth)
    assert r.status_code == 200
    doc = r.json()
    assert doc["id"] == 1
    assert doc["title"] == "Заметка"
    assert doc["format"] == "txt"
    assert doc["size"] == len("Привет, мир".encode("utf-8"))
    assert doc["created_at"]
    assert doc["updated_at"]


def test_create_document_default_format(client, auth):
    doc = client.post(API + "/documents", json={"title": "Без формата", "text": "x"}, headers=auth).json()
    assert doc["format"] == "txt"


def test_get_document_full(client, auth):
    created = client.post(API + "/documents", json={"title": "Док", "text": "Содержимое"}, headers=auth).json()
    r = client.get(API + f"/documents/{created['id']}", headers=auth)
    assert r.status_code == 200
    body = r.json()
    assert body["text"] == "Содержимое"
    assert body["title"] == "Док"
    assert body["format"] == "txt"


def test_get_document_not_found(client, auth):
    r = client.get(API + "/documents/999", headers=auth)
    assert r.status_code == 404
    assert r.json()["error"]["code"] == "not_found"


def test_list_documents_and_query(client, auth):
    client.post(API + "/documents", json={"title": "Список покупок", "text": "молоко, хлеб"}, headers=auth)
    client.post(API + "/documents", json={"title": "Отчёт", "text": "итоги месяца"}, headers=auth)
    items = client.get(API + "/documents", headers=auth).json()["items"]
    assert len(items) == 2
    assert items[0]["title"] == "Отчёт"
    assert set(items[0].keys()) == {"id", "title", "format", "size", "created_at", "updated_at"}
    items = client.get(API + "/documents?query=молоко", headers=auth).json()["items"]
    assert len(items) == 1
    assert items[0]["title"] == "Список покупок"
    items = client.get(API + "/documents?query=ОТЧЁТ", headers=auth).json()["items"]
    assert len(items) == 1


def test_download_txt(client, auth):
    created = client.post(API + "/documents", json={"title": "Док", "text": "строка 1\nстрока 2"}, headers=auth).json()
    r = client.get(API + f"/documents/{created['id']}/download", headers=auth)
    assert r.status_code == 200
    assert r.content.decode("utf-8") == "строка 1\nстрока 2"
    assert r.headers["content-type"].startswith("text/plain")
    assert "attachment" in r.headers["content-disposition"]
    assert client.get(API + "/documents/999/download", headers=auth).status_code == 404


def test_create_and_download_pdf(client, auth):
    r = client.post(API + "/documents", json={"title": "Отчёт", "text": "Первая строка\nВторая строка", "format": "pdf"}, headers=auth)
    assert r.status_code == 200, r.text
    doc = r.json()
    assert doc["format"] == "pdf"
    assert doc["size"] > 100
    r = client.get(API + f"/documents/{doc['id']}/download", headers=auth)
    assert r.status_code == 200
    assert r.content[:5] == b"%PDF-"
    assert r.headers["content-type"].startswith("application/pdf")
    assert r.headers["content-disposition"].endswith('.pdf"')


def test_pdf_validation(client, auth):
    assert client.post(API + "/documents", json={"title": "", "text": "x"}, headers=auth).status_code == 422
    assert client.post(API + "/documents", json={"title": "x", "text": "x", "format": "docx"}, headers=auth).status_code == 422


def test_render_pdf_direct():
    data = render_pdf("Заголовок", "Текст документа\n\nНовый абзац")
    assert data[:5] == b"%PDF-"
    assert len(data) > 200


def test_pdf_font_found():
    # На сервере сборки (Windows) или Linux с fonts-dejavu должен найтись TrueType-шрифт
    assert find_pdf_font() is not None


def test_send_telegram_always_503(client, auth):
    created = client.post(API + "/documents", json={"title": "Док", "text": "x"}, headers=auth).json()
    for doc_id in (created["id"], 999):
        r = client.post(API + f"/documents/{doc_id}/send-telegram", headers=auth)
        assert r.status_code == 503
        assert r.json() == {
            "error": {"code": "telegram_not_connected", "message": "Telegram не подключён: TDLib отложен (ADR-036)"}
        }


def test_document_size_counts_utf8(client, auth):
    doc = client.post(API + "/documents", json={"title": "Я", "text": "ёжик"}, headers=auth).json()
    assert doc["size"] == len("ёжик".encode("utf-8"))
