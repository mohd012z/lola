from __future__ import annotations
import json,uuid
class Scheduler:
    def __init__(self,store):self.store=store
    def add(self,payload):
        if payload.get('creates_schedule'):raise ValueError('recursive scheduling denied')
        sid=uuid.uuid4().hex;self.store.execute('INSERT INTO schedules(id,payload,enabled,version) VALUES(?,?,1,1)',(sid,json.dumps(payload)));return sid
    def list(self):return [dict(id=r['id'],payload=json.loads(r['payload']),enabled=bool(r['enabled'])) for r in self.store.query_all('SELECT id,payload,enabled FROM schedules')]
