package top.iencand.translex.client.screen.floating;

// Adapted from BazaarFill FloatingUI. Kept in the Translex namespace for co-installation.

/** Pixel-aligned rounded geometry shared by rendering and control hit testing. */
public final class RoundedRect {
    private RoundedRect() { }
    public static int radius(int width,int height,int requested) {
        return Math.max(0,Math.min(requested,Math.min(width,height)/2));
    }
    public static int inset(int radius,int row) {
        if(radius<=0)return 0;
        double dy=radius-row-0.5;
        return Math.max(0,(int)Math.ceil(radius-Math.sqrt(Math.max(0,radius*radius-dy*dy))-0.5));
    }
    public static boolean contains(int x,int y,int width,int height,int radius,double px,double py) {
        if(!new Rect(x,y,Math.max(0,width),Math.max(0,height)).contains(px,py))return false;
        int r=radius(width,height,radius),row=(int)Math.floor(py-y);
        int edge=row<r?inset(r,row):row>=height-r?inset(r,height-1-row):0;
        return px>=x+edge&&px<x+width-edge;
    }
}
