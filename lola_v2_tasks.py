from __future__ import annotations
from dataclasses import dataclass,field
@dataclass
class TaskNode: id:str; fn:object; deps:set[str]=field(default_factory=set); state:str='queued'; result:object=None
class TaskGraph:
    def __init__(self):self.nodes={}
    def add(self,node):
        if node.id in self.nodes:raise ValueError('duplicate task')
        self.nodes[node.id]=node
    def run(self,budget):
        done=set()
        while len(done)<len(self.nodes):
            ready=[n for n in self.nodes.values() if n.id not in done and n.deps<=done]
            if not ready:raise RuntimeError('cycle or missing dependency')
            for n in ready[:max(1,budget.workers)]: n.state='running'; n.result=n.fn(); n.state='complete'; done.add(n.id)
        return {k:n.result for k,n in self.nodes.items()}
