package com.maxplanner.engine;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;

/** A number, or a piecewise-linear curve [[x, y], ...] (the website's R(...)). */
public final class Curve
{
	public static final Curve ZERO = new Curve(0, null);

	private final double c;
	private final double[][] p;

	private Curve(double c, double[][] p)
	{
		this.c = c;
		this.p = p;
	}

	public static Curve of(double c)
	{
		return new Curve(c, null);
	}

	public static Curve of(JsonElement e)
	{
		if (e == null || e.isJsonNull())
		{
			return ZERO;
		}
		if (e.isJsonPrimitive())
		{
			return new Curve(e.getAsDouble(), null);
		}
		JsonArray a = e.getAsJsonArray();
		double[][] p = new double[a.size()][2];
		for (int i = 0; i < a.size(); i++)
		{
			JsonArray pt = a.get(i).getAsJsonArray();
			p[i][0] = pt.get(0).getAsDouble();
			p[i][1] = pt.get(1).getAsDouble();
		}
		return new Curve(0, p);
	}

	public boolean isConst()
	{
		return p == null;
	}

	public double at(double x)
	{
		if (p == null)
		{
			return c;
		}
		int n = p.length;
		if (x <= p[0][0])
		{
			return p[0][1];
		}
		if (x >= p[n - 1][0])
		{
			return p[n - 1][1];
		}
		for (int i = 1; i < n; i++)
		{
			if (x <= p[i][0])
			{
				double x0 = p[i - 1][0], y0 = p[i - 1][1], x1 = p[i][0], y1 = p[i][1];
				return x1 == x0 ? y1 : y0 + ((y1 - y0) * (x - x0)) / (x1 - x0);
			}
		}
		return p[n - 1][1];
	}

	/** Highest value anywhere on the curve. */
	public double peak()
	{
		if (p == null)
		{
			return c;
		}
		double m = Double.NEGATIVE_INFINITY;
		for (double[] pt : p)
		{
			m = Math.max(m, pt[1]);
		}
		return m;
	}

	/** Same curve with every value multiplied by k. */
	public Curve scale(double k)
	{
		if (p == null)
		{
			return new Curve(c * k, null);
		}
		double[][] q = new double[p.length][2];
		for (int i = 0; i < p.length; i++)
		{
			q[i][0] = p[i][0];
			q[i][1] = p[i][1] * k;
		}
		return new Curve(0, q);
	}

	/** Same curve with every value capped at 0 (costs only). */
	public Curve capAtZero()
	{
		if (p == null)
		{
			return new Curve(Math.min(c, 0), null);
		}
		double[][] q = new double[p.length][2];
		for (int i = 0; i < p.length; i++)
		{
			q[i][0] = p[i][0];
			q[i][1] = Math.min(p[i][1], 0);
		}
		return new Curve(0, q);
	}
}
