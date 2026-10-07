"""H11: platform-neutral AUTO mobile layout policy consumed by Android UI."""
from __future__ import annotations
from dataclasses import dataclass

@dataclass(frozen=True)
class LayoutState:
    mode:str; panes:tuple[str,...]; toolbar:tuple[str,...]; collapsed:tuple[str,...]

class MobileLayoutPolicy:
    TOOLBAR=("add","voice","tools","stop_or_send")
    def resolve(self,width_dp:int,height_dp:int,keyboard:bool=False,folded:bool=False)->LayoutState:
        landscape=width_dp>height_dp and width_dp>=600
        if landscape and not folded:
            panes=("work","chat","preview") if width_dp>=900 else ("work","chat")
            collapsed=() if width_dp>=900 else ("preview","sources","activity","settings")
            return LayoutState("landscape",panes,self.TOOLBAR,collapsed)
        collapsed=("work","sources","activity","preview","settings")
        if keyboard: collapsed=collapsed+("resource_status",)
        return LayoutState("portrait",("chat",),self.TOOLBAR,collapsed)

    @staticmethod
    def priority()->tuple[str,...]:
        return ("chat_input","send_stop","active_workspace","active_task","sources","activity","resource_online","secondary")
