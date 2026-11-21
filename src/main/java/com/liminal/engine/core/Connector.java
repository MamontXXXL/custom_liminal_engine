package com.liminal.engine.core;

/**
 * Стык на грани модуля: прямоугольник со своим положением, размером и ID.
 *
 * face: 0 север, 1 восток, 2 юг, 3 запад (4 верх и 5 низ зарезервированы на будущее).
 * u: сдвиг вдоль грани, считается по часовой стрелке при взгляде сверху:
 *    север - от западного края, восток - от северного, юг - от восточного, запад - от южного.
 *    Благодаря этому при повороте модуля u, v, w, h не меняются, меняется только грань.
 * v: высота нижнего края стыка от низа модуля.
 * w, h: ширина вдоль грани и высота.
 */
public class Connector {
    public int face;
    public int u;
    public int v;
    public int w;
    public int h;
    public String id = "";

    public Connector() {
    }

    public Connector(int face, int u, int v, int w, int h, String id) {
        this.face = face;
        this.u = u;
        this.v = v;
        this.w = w;
        this.h = h;
        this.id = id;
    }

    /** Форма по умолчанию, например "3x3": используется как ID, пока игрок не задал свой. */
    public String shape() {
        return w + "x" + h;
    }

    public boolean overlaps(Connector o) {
        return face == o.face && u < o.u + o.w && o.u < u + w && v < o.v + o.h && o.v < v + h;
    }
}